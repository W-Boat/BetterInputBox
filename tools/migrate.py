#!/usr/bin/env python3
"""在同一台设备的两份调试应用之间迁移 Journal v1。默认只检查路径。"""

import argparse
from contextlib import closing
import hashlib
import json
from pathlib import Path
import re
import shlex
import sqlite3
import subprocess
import sys
import tempfile


OLD = "dev.wboat.betterinputbox"
NEW = "dev.wboat.betterinputbox.mean"
DB = "journal.db"
STAGE = ".journal-move-v1"
PARTS = (DB, DB + "-wal", DB + "-journal", DB + "-shm")
KEY = re.compile(r"[a-f0-9]{32}(?:\.[a-z0-9]{1,16})?")
TABLES = ("entries", "todos", "words", "pending", "skies")

# Only these local statements are executed to build the destination. Never replay
# arbitrary DDL or copy free pages, config, processed operations or Android metadata.
SCHEMA = (
    "CREATE TABLE entries(id INTEGER PRIMARY KEY AUTOINCREMENT,day TEXT,stamp INTEGER,body TEXT,topic TEXT,files TEXT,hidden INTEGER,expires INTEGER,parent INTEGER,tag TEXT NOT NULL DEFAULT '')",
    "CREATE TABLE todos(id INTEGER PRIMARY KEY AUTOINCREMENT,day TEXT,title TEXT,must INTEGER,done INTEGER DEFAULT 0,word TEXT,source INTEGER,due INTEGER,archived INTEGER DEFAULT 0,position INTEGER)",
    "CREATE TABLE words(token TEXT PRIMARY KEY,title TEXT,hits INTEGER NOT NULL DEFAULT 0)",
    "CREATE TABLE pending(token TEXT PRIMARY KEY,amount INTEGER,draft TEXT,countOnly INTEGER DEFAULT 0)",
    "CREATE TABLE skies(day TEXT PRIMARY KEY,morning TEXT,evening TEXT,last TEXT)",
    "CREATE TABLE config(hour INTEGER)",
    "CREATE TABLE processed(op TEXT UNIQUE)",
    "CREATE INDEX todo_word ON todos(word,done,archived)",
)


class MigrationError(Exception):
    pass


def require(ok, message):
    if not ok:
        raise MigrationError(message)


def validate(db):
    db.execute("PRAGMA trusted_schema=OFF")
    ddl = {row[0] for row in db.execute(
        "SELECT sql FROM sqlite_master WHERE sql IS NOT NULL "
        "AND NOT (type='table' AND name IN ('android_metadata','sqlite_sequence'))"
    )}
    require(db.execute("PRAGMA user_version").fetchone() == (1,) and ddl == set(SCHEMA),
            "仅支持原版 Journal v1 数据库。")
    require(db.execute("PRAGMA integrity_check").fetchall() == [("ok",)], "数据库完整性检查失败。")


def require_empty(path):
    with closing(sqlite3.connect(path)) as db:
        validate(db)
        for table in (*TABLES, "processed", "sqlite_sequence"):
            require(not db.execute(f"SELECT 1 FROM {table} LIMIT 1").fetchone(),
                    "新版已有记录或使用历史，已停止。")
        require(db.execute("SELECT rowid=1 AND hour=4 FROM config").fetchall() == [(1,)],
                "新版换日设置已修改，已停止。")


def attachments(db):
    result = {}
    error = "附件信息异常，已停止。"
    for (raw,) in db.execute("SELECT files FROM entries"):
        require(isinstance(raw, str), error)
        items = json.loads(raw)
        require(isinstance(items, list), error)
        for item in items:
            require(isinstance(item, dict) and set(item) == {"key", "name", "type", "size"}, error)
            key, size = item["key"], item["size"]
            require(all(isinstance(item[k], str) for k in ("key", "name", "type")) and
                    KEY.fullmatch(key) and type(size) is int and size >= 0 and
                    result.setdefault(key, size) == size, error)
    return result


def rebuild(source, output):
    with closing(sqlite3.connect(source)) as src, closing(sqlite3.connect(output)) as dst:
        validate(src)
        with dst:
            for statement in SCHEMA:
                dst.execute(statement)
            dst.execute("PRAGMA user_version=1")
            dst.execute("INSERT INTO config VALUES (4)")
            count = 0
            for table in TABLES:
                where = " WHERE topic <> 'PRIVATE' AND expires IS NULL" if table == "entries" else ""
                rows = src.execute(f"SELECT * FROM {table}{where} ORDER BY rowid")
                params = ','.join('?' for _ in rows.description)
                count += dst.executemany(f"INSERT INTO {table} VALUES ({params})", rows).rowcount
            require(count, "旧版没有可迁移的记录。")
            for table, column in (("entries", "parent"), ("todos", "source")):
                dst.execute(f"UPDATE {table} SET {column}=NULL WHERE {column} NOT IN (SELECT id FROM entries)")
        validate(dst)
        return count, attachments(dst)


def adb(*args, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE):
    return subprocess.run(["adb", *args], stdin=stdin, stdout=stdout, stderr=subprocess.PIPE,
                          check=True, timeout=900).stdout


def connect():
    # Pin one transport, even if another device connects during the copy.
    rows = [line for line in adb("devices", "-l").splitlines()[1:] if line.strip()]
    match = len(rows) == 1 and re.fullmatch(rb"\S+\s+device\s+.*?transport_id:(\d+)\s*", rows[0])
    require(match, "请只连接一台已授权的设备，并使用新版 Android SDK Platform-Tools。")
    return Device(match[1].decode("ascii"))


class Device:
    def __init__(self, transport):
        self.transport = transport

    def shell(self, command, **streams):
        # shell v2 without a PTY preserves binary stdin/stdout and remote exit codes.
        return adb("-t", self.transport, "shell", "-T", command, **streams)

    def app(self, package, script, **streams):
        require(package in (OLD, NEW), "应用 ID 不匹配。")
        return self.shell(shlex.join(["run-as", package, "sh", "-c", "set -eu\numask 077\n" + script]),
                          **streams)

    def stop(self, package):
        require(package in (OLD, NEW), "应用 ID 不匹配。")
        self.shell(f"am force-stop --user 0 {package}")


TARGET = r'''
for d in databases files files/attachments; do
    [ ! -L "$d" ]
    if [ -e "$d" ]; then [ -d "$d" ] && [ -x "$d" ] && [ -r "$d" ] || exit 1; fi
done
for f in files/attachments/* files/attachments/.[!.]* files/attachments/..?*; do
    [ ! -e "$f" ] && [ ! -L "$f" ] || exit 1
done
'''
READY = TARGET + f'[ ! -e {STAGE} ] && [ ! -L {STAGE} ] || exit 1\n'
STAGED = f'''s={STAGE}
for d in "$s" "$s/media" "$s/old"; do
    [ ! -L "$d" ] && [ -d "$d" ] || exit 1
done
'''
SOURCE = '[ ! -L databases ] && [ -d databases ] && [ ! -L databases/journal.db ] && [ -f databases/journal.db ] || exit 1\n'
REGULAR = '[ ! -L "$p" ] && [ -f "$p" ] && [ "$(stat -c %h "$p")" = 1 ] || exit 1\n'


def inventory(device, package):
    script = (SOURCE if package == OLD else TARGET) + '''
for p in databases/journal.db*; do
    [ ! -L "$p" ]
    if [ ! -e "$p" ]; then continue; fi
    case "$p" in
        databases/journal.db|databases/journal.db-wal|databases/journal.db-journal|databases/journal.db-shm) ;;
        *) exit 1 ;;
    esac
''' + REGULAR + 'sha256sum "$p"\ndone'
    result = {}
    for line in device.app(package, script).splitlines():
        match = re.fullmatch(rb"([0-9a-f]{64})\s+\*?databases/([a-z.-]+)", line)
        require(match and match[2].decode() in PARTS, "无法核验数据库文件。")
        result[match[2].decode()] = match[1].decode()
    require(DB in result or (not result and package == NEW), "数据库缺失或日志不完整。")
    return result


def digest(stream):
    stream.seek(0)
    value = hashlib.file_digest(stream, "sha256").hexdigest()
    stream.seek(0)
    return value


def snapshot(device, package, directory, hashes):
    directory.mkdir()
    for name, expected in hashes.items():
        if name == DB + "-shm":  # SQLite regenerates the transient WAL index.
            continue
        with (directory / name).open('x+b') as stream:
            device.app(package, f'[ ! -L databases ]\np=databases/{name}\n' + REGULAR + 'cat "$p"',
                       stdout=stream)
            require(digest(stream) == expected, "数据库传输不完整或发生变化。")
    return directory / DB


def upload(device, stream, name, expected):
    device.app(NEW, STAGED + f'''set -C
cat > "$s/{name}"
hash=$(sha256sum "$s/{name}")
[ "${{hash%% *}}" = {expected} ]''', stdin=stream)


def copy_file(device, directory, key, size):
    require(KEY.fullmatch(key), "附件路径无效。")
    guard = f'''[ ! -L files ]
[ ! -L files/attachments ]
p=files/attachments/{key}
''' + REGULAR
    with tempfile.TemporaryFile(dir=directory) as stream:
        device.app(OLD, guard + 'cat "$p"', stdout=stream)
        expected = digest(stream)
        require(stream.seek(0, 2) == size and
                device.app(OLD, guard + 'sha256sum "$p"').split()[:1] == [expected.encode()],
                "附件大小或校验值不符。")
        stream.seek(0)
        upload(device, stream, f"media/{key}", expected)


def publish(device, previous):
    # Link the DB last. ln without -f atomically refuses an occupied name. If the
    # verified empty DB changed, restore it without replacing any concurrent file.
    backup = ""
    for name, value in previous.items():
        backup += f'''mv databases/{name} "$s/old/"
p="$s/old/{name}"
{REGULAR}hash=$(sha256sum "$p")
[ "${{hash%% *}}" = {value} ]
'''
    device.app(NEW, TARGET + STAGED + r'''
p="$s/journal.db"
''' + REGULAR + r'''
mkdir -p files/attachments databases
rollback() {
    set +e
    if [ "$s/journal.db" -ef databases/journal.db ]; then return; fi
    for f in "$s"/media/*; do
        dst="files/attachments/${f##*/}"
        if [ -f "$f" ] && [ "$f" -ef "$dst" ]; then rm "$dst"; fi
    done
    for f in "$s"/old/*; do
        if [ -f "$f" ]; then ln "$f" databases/ && rm "$f"; fi
    done
}
trap rollback EXIT
for p in "$s"/media/*; do
    if [ ! -e "$p" ] && [ ! -L "$p" ]; then continue; fi
''' + REGULAR + r'''
    ln "$p" files/attachments/
done
''' + backup + r'''
for p in databases/journal.db*; do [ ! -e "$p" ] && [ ! -L "$p" ] || exit 1; done
ln "$s/journal.db" databases/
trap - EXIT
rm -f "$s"/old/journal.db*
''')


def migrate(device, root):
    device.stop(OLD)
    device.stop(NEW)
    previous = inventory(device, NEW)
    if previous:
        require_empty(snapshot(device, NEW, root / "target", previous))
    original = inventory(device, OLD)
    count, media = rebuild(snapshot(device, OLD, root / "source", original), root / DB)
    device.app(NEW, READY + f"mkdir {STAGE} && mkdir {STAGE}/media {STAGE}/old")
    try:
        with (root / DB).open("rb") as stream:
            upload(device, stream, DB, digest(stream))
        for key, size in media.items():
            copy_file(device, root, key, size)
        require(original == inventory(device, OLD), "旧版数据已变化，已停止。")
        device.stop(NEW)
        require(previous == inventory(device, NEW), "新版数据已变化，已停止。")
        publish(device, previous)
    finally:
        # Leave a prior DB in place for manual recovery if a concurrent writer
        # blocked rollback. Never recursively remove the backup directory.
        device.app(NEW, STAGED + 'rm -f "$s"/media/* "$s/journal.db"\nrmdir "$s/media" "$s/old" "$s"')
    print(f"迁移完成，共 {count} 条记录、{len(media)} 个附件。请打开新版核对，保留旧版。")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument("--apply", action="store_true", help="停止两份应用并导入日记和附件")
    parser.add_argument("--confirm-empty", action="store_true", help="确认新版没有数据且换日设置为默认值")
    args = parser.parse_args(argv)
    if args.apply != args.confirm_empty:
        parser.error("正式迁移必须同时指定 --apply --confirm-empty")
    try:
        device = connect()
        device.app(OLD, SOURCE)
        device.app(NEW, READY)
        if not args.apply:
            print("两份调试应用可访问，旧版日记库存在。未读取记录或写入，新版空库将在正式迁移时核验。")
            return 0
        with tempfile.TemporaryDirectory(prefix="journal-") as directory:
            migrate(device, Path(directory))
        return 0
    except MigrationError as exc:
        print(exc, file=sys.stderr)
    except FileNotFoundError:
        print("未找到 adb 或所需文件。请检查 Android SDK Platform-Tools 和本机临时目录。", file=sys.stderr)
    except (subprocess.SubprocessError, OSError, sqlite3.Error, ValueError, RecursionError, KeyboardInterrupt):
        print("操作中止。请检查设备授权、调试版本、目标空目录、空间与数据库。若传输中断，请先核对新版并保留旧版。", file=sys.stderr)
    return 1


if __name__ == "__main__":
    sys.exit(main())
