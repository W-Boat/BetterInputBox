"""Synthetic SQLite and local shell tests. No adb or Android device is used."""

from contextlib import closing, redirect_stderr, redirect_stdout
from io import StringIO
import json
import os
from pathlib import Path
import shlex
import shutil
import sqlite3
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import migrate as m


KEY = "1a" * 16 + ".txt"
DATA = b"\0hello\n\r\n\x1a\xff"
META = {"key": KEY, "name": "../../bad; echo bad", "type": "text/plain", "size": len(DATA)}
DEVICE = b"List of devices attached\nsynthetic device model:fake transport_id:12\n"
APPLY = ["--apply", "--confirm-empty"]
SH = shutil.which("sh")
if os.name == "nt" and not SH and shutil.which("git"):
    git_sh = Path(shutil.which("git")).parent.parent / "usr/bin/sh.exe"
    if git_sh.is_file():
        SH = str(git_sh)


def create(path, sql=""):
    path.parent.mkdir(parents=True, exist_ok=True)
    with closing(sqlite3.connect(path)) as db:
        db.executescript(";".join(m.SCHEMA) + "; PRAGMA user_version=1; INSERT INTO config VALUES(4);"
                          "CREATE TABLE android_metadata (locale TEXT); INSERT INTO android_metadata VALUES ('zh_CN');" + sql)


class MigrationTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.old = self.root / "old"
        self.new = self.root / "new"
        self.new.mkdir()
        self.src = self.old / "databases" / m.DB
        self.dst = self.new / "databases" / m.DB
        self.media = Path("files/attachments") / KEY
        create(self.src, """
            UPDATE config SET hour=9;
            INSERT INTO processed VALUES ('old-op');
            INSERT INTO entries(id,topic,body,files,hidden,expires,parent) VALUES
                (1,'PRIVATE','excluded-1','invalid',1,NULL,NULL),
                (2,'OTHER','excluded-2','invalid',1,123,NULL),
                (3,'DIARY','kept','[]',1,NULL,1);
            INSERT INTO todos(id,title,source) VALUES(6,'first',1),(7,'second',3);
            INSERT INTO words VALUES ('x', NULL, 2);
            INSERT INTO pending VALUES ('y', 1, '', 1);
            INSERT INTO skies VALUES ('2026-01-01',NULL,NULL,'last');
        """)
        self.set_meta(META)
        (self.old / self.media).parent.mkdir(parents=True)
        (self.old / self.media).write_bytes(DATA)
        (self.old / self.media).with_name("orphan").write_bytes(b"not referenced")
        self.calls = []
        mock = patch.object(m, "adb", side_effect=self.fake_adb)
        self.addCleanup(mock.stop)
        self.adb = mock.start()

    def set_meta(self, item):
        with closing(sqlite3.connect(self.src)) as db, db:
            db.execute("UPDATE entries SET files=? WHERE id=3", (json.dumps([item]),))

    def fake_adb(self, *args, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE):
        if args == ("devices", "-l"):
            return DEVICE
        self.assertEqual(args[:4], ("-t", "12", "shell", "-T"))
        self.calls.append(args[-1])
        words = shlex.split(args[-1])
        if words[:4] == ["am", "force-stop", "--user", "0"]:
            self.assertIn(words[4], (m.NEW, m.OLD))
            return b""
        self.assertEqual(words[:4], ["run-as", words[1], "sh", "-c"])
        cwd = {m.OLD: self.old, m.NEW: self.new}[words[1]]
        env = os.environ.copy()
        env["PATH"] = str(Path(SH).parent) + os.pathsep + env["PATH"]
        return subprocess.run([SH, "-c", words[4]], cwd=cwd, env=env, stdin=stdin,
                              stdout=stdout, stderr=subprocess.PIPE, check=True).stdout

    def test_exact_consent_and_one_transport(self):
        with redirect_stderr(StringIO()):
            for flags in (["--apply"], ["--confirm-empty"], ["--app", "--confirm-empty"]):
                with self.assertRaises(SystemExit):
                    m.main(flags)
        self.adb.assert_not_called()
        self.adb.side_effect = None
        for response in (b"", DEVICE + b"second device transport_id:5\n", DEVICE.replace(b"device ", b"offline ")):
            self.adb.return_value = response
            with self.assertRaises(m.MigrationError):
                m.connect()

    def test_unsafe_file_metadata(self):
        for i, bad in enumerate(({"key": "../prefs"}, {"key": KEY + ";date"}, {"key": KEY + "\n"},
                                 {"key": "a" * 32 + "/x"}, {"size": True}, {"size": -1})):
            self.set_meta(dict(META, **bad))
            with self.assertRaises(m.MigrationError):
                m.rebuild(self.src, self.root / str(i))

    def test_all_user_tables_and_non_default_target_refused(self):
        for i, sql in enumerate(("INSERT INTO todos DEFAULT VALUES", "INSERT INTO words VALUES('x',null,1)",
                                 "INSERT INTO entries DEFAULT VALUES; DELETE FROM entries", "UPDATE config SET hour=5",
                                 "INSERT INTO skies DEFAULT VALUES", "INSERT INTO processed VALUES('a')",
                                 "INSERT INTO pending DEFAULT VALUES", "PRAGMA user_version=2", "CREATE TABLE extra(k)")):
            path = self.root / str(i)
            create(path, sql)
            with self.assertRaises(m.MigrationError):
                m.require_empty(path)

    def test_bad_database_refused(self):
        self.src.write_bytes(b"corrupted")
        with self.assertRaises(sqlite3.DatabaseError):
            m.rebuild(self.src, self.root / "copy")

    @unittest.skipUnless(SH, "requires POSIX sh or Git for Windows")
    def test_dry_run_only_stats_paths(self):
        with redirect_stdout(StringIO()):
            self.assertEqual(m.main([]), 0)
        self.assertEqual(len(self.calls), 2)
        self.assertNotRegex(" ".join(self.calls), r"force-stop|cat |sha256|mkdir|rm |shared_prefs")

    @unittest.skipUnless(SH, "requires POSIX sh or Git for Windows")
    def test_empty_target_and_wal_source(self):
        create(self.dst)
        with closing(sqlite3.connect(self.src)) as db:
            db.execute("PRAGMA journal_mode=WAL")
            db.execute("UPDATE entries SET body='from WAL' WHERE id=3")
            db.commit()
            prev = {p: p.read_bytes() for p in self.old.rglob("*") if p.is_file()}
            with redirect_stdout(StringIO()):
                m.migrate(m.connect(), self.root)
            self.assertEqual(prev, {p: p.read_bytes() for p in self.old.rglob("*") if p.is_file()})
        with closing(sqlite3.connect(self.dst)) as db:
            m.validate(db)
            self.assertEqual(db.execute("SELECT id,body,hidden,parent FROM entries").fetchall(), [(3,"from WAL",1,None)])
            self.assertEqual(db.execute("SELECT source FROM todos ORDER BY id").fetchall(), [(None,), (3,)])
            self.assertEqual(db.execute("SELECT hour FROM config").fetchall(), [(4,)])
            self.assertFalse(db.execute("SELECT 1 FROM processed").fetchall())
        self.assertNotIn(b"excluded-", self.dst.read_bytes())
        self.assertEqual((self.new / self.media).read_bytes(), DATA)
        self.assertEqual(list((self.new / self.media).parent.iterdir()), [self.new / self.media])
        self.assertNotRegex(" ".join(self.calls), "shared_prefs|orphan|echo bad")
        self.assertFalse((self.new / m.STAGE).exists())

    @unittest.skipUnless(SH, "requires POSIX sh or Git for Windows")
    def test_new_target_no_attachments(self):
        with closing(sqlite3.connect(self.src)) as db, db:
            db.execute("UPDATE entries SET files='[]'")
        with redirect_stdout(StringIO()):
            self.assertEqual(m.main(APPLY), 0)
        self.assertTrue(self.dst.is_file())
        self.assertFalse((self.new / self.media).exists())

    @unittest.skipUnless(SH, "requires POSIX sh or Git for Windows")
    def test_target_wal_nonempty_refused_before_source_copy(self):
        create(self.dst)
        with closing(sqlite3.connect(self.dst)) as db:
            db.execute("PRAGMA journal_mode=WAL")
            db.execute("INSERT INTO entries DEFAULT VALUES")
            db.commit()
            with self.assertRaisesRegex(m.MigrationError, "新版已有记录"):
                m.migrate(m.connect(), self.root)
            self.assertEqual(db.execute("SELECT count(*) FROM entries").fetchone(), (1,))
        self.assertFalse(any(c.startswith("run-as " + m.OLD + " ") for c in self.calls))

    @unittest.skipUnless(SH, "requires POSIX sh or Git for Windows")
    def test_target_attachment_and_source_hardlink_refused(self):
        (self.new / self.media).parent.mkdir(parents=True)
        (self.new / self.media).write_bytes(b"keep")
        with self.assertRaises(subprocess.CalledProcessError):
            m.inventory(m.connect(), m.NEW)
        self.assertEqual((self.new / self.media).read_bytes(), b"keep")
        os.link(self.old / self.media, self.old / "other")
        with self.assertRaises(subprocess.CalledProcessError):
            m.copy_file(m.connect(), self.root, KEY, len(DATA))
        self.assertEqual(len(self.calls), 2)

    @unittest.skipUnless(SH, "requires POSIX sh or Git for Windows")
    def test_reject_unfinished_stage(self):
        old = self.new / m.STAGE / "old" / m.DB
        create(old)
        before = old.read_bytes()
        with redirect_stderr(StringIO()):
            self.assertEqual(m.main(APPLY), 1)
        self.assertEqual(old.read_bytes(), before)
        self.assertNotIn("force-stop", " ".join(self.calls))

    @unittest.skipUnless(SH, "requires POSIX sh or Git for Windows")
    def test_reject_symbolic_directory(self):
        try:
            (self.new / "files").symlink_to(self.root, target_is_directory=True)
        except OSError as error:
            self.skipTest(f"Symlinks not available: {error}")
        with self.assertRaises(subprocess.CalledProcessError):
            m.inventory(m.connect(), m.NEW)

    @unittest.skipUnless(SH, "requires POSIX sh or Git for Windows")
    def test_truncated_attachment_stops_before_publication(self):
        (self.old / self.media).write_bytes(DATA[:-1])
        with self.assertRaisesRegex(m.MigrationError, "附件大小或校验值不符"):
            m.migrate(m.connect(), self.root)
        self.assertFalse(self.dst.exists())
        self.assertFalse((self.new / m.STAGE).exists())

    @unittest.skipUnless(SH, "requires POSIX sh or Git for Windows")
    def test_change_at_publication_rolls_back(self):
        create(self.dst)
        device = m.connect()
        before = m.inventory(device, m.NEW)
        with closing(sqlite3.connect(self.dst)) as db, db:
            db.execute("INSERT INTO words VALUES('new',null,4)")
        prior = self.dst.read_bytes()
        stage = self.new / m.STAGE
        (stage / "old").mkdir(parents=True)
        (stage / "media").mkdir()
        (stage / "media" / KEY).write_bytes(DATA)
        (stage / m.DB).write_bytes(b"replacement")
        with self.assertRaises(subprocess.CalledProcessError):
            m.publish(device, before)
        self.assertEqual(self.dst.read_bytes(), prior)
        self.assertFalse((self.new / self.media).exists())


if __name__ == "__main__":
    unittest.main()
