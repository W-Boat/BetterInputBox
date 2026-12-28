(function () {
    'use strict';

    const B = window.B;
    const { el, btn, row, group, field, call, go, toast } = B;
    const filters = ['全部', '未完成', '词义', '链接', '图片', '附件', '私密'];
    const isImage = file => /^image\//i.test(file.mime);
    const privateTitle = e => e.expires ? '临时私密记录' : '私密记录';
    const topicLabel = name => B.state.topics.find(t => t.name === name)?.label || '记录';
    const expired = e => !e || (e.expires != null && e.expires <= Date.now());
    const heading = e => e.hidden ? privateTitle(e) :
        (e.text.trimStart().split(/\r?\n/, 1)[0].slice(0, 80) || e.files[0]?.name || '记录');
    const status = t => t.done ? '已完成' : t.archived ? '已留在过去' : '未完成';
    const byId = id => B.state.entries.find(e => e.id === id);
    // Edits beyond the preview boundary may leave the entire public snapshot unchanged.
    let lastEdit = 0;

    function taskRow(t) {
        const carry = t.day < B.state.today && !t.archived && !t.done;
        const open = () => t.archived ? go('history', { day: t.day }) : go('edit', { id: t.id });
        const task = row(t.title, [t.day, status(t), t.word].filter(Boolean).join(' · '), null, open);
        if (!carry) return task;
        return el('div', 'library-paired', task,
            btn('带到今天', async () => {
                await call('carry', { id: t.id, forward: true });
                await B.refresh();
                toast('已带到今天');
            }, '', 'bare'));
    }

    function entryRow(e, snippet, q) {
        let title = privateTitle(e);
        const meta = [e.day, B.time(e.time)];
        if (!e.hidden) {
            const at = q ? e.text.toLowerCase().indexOf(q) : 0;
            const excerpt = at > 35 ? '…' + e.text.slice(at - 28) : e.text;
            title = (snippet || excerpt).trim().replace(/\s+/g, ' ') || heading(e);
            if (title.length > 90) title = title.slice(0, 89) + '…';
            if (e.tag) meta.push(e.tag);
            const file = q && e.files.find(f => f.name.toLowerCase().includes(q) || f.mime.toLowerCase().includes(q) || String(f.size) === q);
            if (file && title !== file.name) meta.push(file.name);
            else if (e.files.length) meta.push(`${e.files.length} 个附件`);
            if (e.parent != null) meta.push('有原文');
        }
        const item = row(title, meta.join(' · '), null, () => go('detail', { id: e.id }));
        item.classList.add('library-entry');
        return item;
    }

    function wordRow(w) {
        const count = w.count || w.title == null ? el('span', 'library-count', `${w.count} 次`) : null;
        return row(w.token, w.title ?? '只计次', count, () => go('words', { token: w.token }));
    }

    B.page('search', '查找', root => {
        let filter = '全部', query = '', snapshot, editAt, timer, revision = 0;
        const limits = new Map();
        const results = el('div', 'library-results');
        const search = B.search('关键词、课程、文件名或日期', '', value => {
            query = value.trim();
            update(true);
        });
        const strip = B.segment('查找范围', filters, 0, index => {
            const next = filters[index];
            if (filter === '私密' || ['词义', '未完成', '私密'].includes(next)) topics.input.value = '';
            filter = next;
            reveal();
            update(true);
        });
        strip.classList.add('library-filters');
        const topics = B.select('主题', '', [['', '全部主题'], ...B.state.topics.map(t => [t.name, t.label])], value => {
            const next = value === 'PRIVATE' ? '私密' : '全部';
            if (next !== filter) {
                filter = next;
                strip.control.update(filters.indexOf(filter));
                reveal();
            }
            update(true);
        });
        topics.classList.add('library-topic');
        root.actions(topics);
        root.replaceChildren(el('div', 'library-search', search, strip), results);

        // Keep the selected segment in view even when the theme selector changes the filter.
        function edges() {
            strip.classList.toggle('has-start', strip.scrollLeft > 1);
            strip.classList.toggle('has-end', strip.scrollLeft + strip.clientWidth < strip.scrollWidth - 1);
        }
        function reveal() {
            const width = strip.scrollWidth / filters.length;
            const left = width * filters.indexOf(filter);
            if (left < strip.scrollLeft + 10 || left + width > strip.scrollLeft + strip.clientWidth - 10) {
                strip.scrollLeft = left + (width - strip.clientWidth) / 2;
            }
            edges();
        }
        strip.addEventListener('scroll', edges, { passive: true });
        const size = new ResizeObserver(reveal);
        size.observe(strip);
        root.signal.addEventListener('abort', () => {
            clearTimeout(timer);
            size.disconnect();
        }, { once: true });

        function render(snippets, pending = false, failed = false) {
            const topic = topics.input.value;
            const q = query.toLowerCase();
            const contains = value => value?.toLowerCase().includes(q);
            const all = filter === '全部';
            const words = filter === '词义' || (all && q && !topic) ?
                snapshot.words.filter(w => contains(w.token) || contains(w.title)) : [];
            const tasks = (all || filter === '未完成') && (!topic || topic === 'WORDS') ?
                snapshot.todos.filter(t => (all || (!t.done && !t.archived)) &&
                    (contains(t.title) || contains(t.word) || contains(t.day))).reverse() : [];
            const entries = snapshot.entries.filter(e => {
                if (expired(e) || (topic && e.topic !== topic)) return false;
                if (filter === '私密') return e.hidden && contains(e.day);
                if (e.hidden || filter === '词义' || filter === '未完成') return false;
                if (filter === '图片' && !e.files.some(isImage)) return false;
                if (filter === '附件' && !e.files.length) return false;
                if (filter === '链接' && e.topic !== 'LINK' && !e.hasLink && !/https?:\/\//i.test(e.text)) return false;
                return !q || snippets.has(e.id) || contains(e.text) || contains(e.day) || contains(e.tag) ||
                    contains(topicLabel(e.topic)) || e.files.some(f => contains(f.name) || contains(f.mime) || String(f.size) === q);
            }).reverse();

            // Bound the number of mounted Mean rows per category, including on an empty query.
            const groups = [words, tasks, entries].filter(items => items.length).length;
            const sections = [];
            function section(name, items, make) {
                if (!items.length) return;
                const list = group(groups > 1 ? name : '');
                const more = btn('显示更多', () => append(32), 'more', 'bare');
                let offset = 0;
                function append(amount) {
                    more.remove();
                    const batch = items.slice(offset, offset + amount);
                    list.append(...batch.map(make));
                    offset += batch.length;
                    limits.set(name, offset);
                    if (offset < items.length) list.append(more);
                }
                append(Math.max(limits.get(name) || 0, groups > 1 && name !== '记录' ? 8 : 32));
                sections.push(list);
            }
            section('词义', words, wordRow);
            section('事项', tasks, taskRow);
            section('记录', entries, e => entryRow(e, snippets.get(e.id), q));
            if (failed) sections.push(row('完整正文搜索失败', '', btn('重试', () => update(false), 'refresh', 'icon')));
            else if (!groups && pending) B.busy(results);
            else if (!groups) sections.push(B.hint('没有匹配的记录'));
            if (sections.length) results.replaceChildren(...sections);
        }

        function update(reset) {
            clearTimeout(timer);
            const ticket = ++revision;
            snapshot = B.state;
            editAt = lastEdit;
            if (reset) {
                limits.clear();
                root.scrollTop = 0;
            }
            search.input.placeholder = filter === '私密' ? '仅按日期查找' : '关键词、课程、文件名或日期';
            search.input.setAttribute('aria-label', search.input.placeholder);
            // Only the native side has the rest of long entries. Never submit a private search.
            const full = query && !['词义', '未完成', '私密'].includes(filter) && topics.input.value !== 'WORDS' &&
                snapshot.entries.some(e => !e.hidden && (e.truncated ?? e.text.length >= 300));
            render(new Map(), !!full);
            if (!full) return;
            timer = setTimeout(async () => {
                let matches;
                try {
                    matches = await call('search', { query });
                } catch (_) {
                    if (!root.signal.aborted && ticket === revision) render(new Map(), false, true);
                    return;
                }
                if (root.signal.aborted || ticket !== revision) return;
                render(new Map(matches.map(hit => [hit.id, hit.snippet])));
            }, 145);
        }

        root.onResume = root.onUpdate = () => { if (snapshot !== B.state || editAt !== lastEdit) update(false); };
        update(true);
    });

    // Keep the screen protected while a private record or its preview is on the stack.
    function protection(root) {
        let active = false, timeout, ready;
        function protect() {
            if (!active) {
                active = true;
                ready = B.guard(true);
            }
        }
        function release() {
            clearTimeout(timeout);
            if (active) {
                active = false;
                ready = null;
                B.guard(false);
            }
        }
        function watch(e, onExpire) {
            clearTimeout(timeout);
            if (e.hidden || e.expires) protect();
            if (e.expires) timeout = setTimeout(onExpire, Math.max(0, e.expires - Date.now()));
            return ready;
        }
        root.signal.addEventListener('abort', () => {
            // The page can remain visible during the departure animation.
            if (active) root.replaceChildren();
            release();
        }, { once: true });
        return { protect, release, watch };
    }

    function link(text) {
        const url = text.match(/https?:\/\/[^\s<>"，。]+/i)?.[0] ||
            (/^[a-z0-9.-]+\.[a-z]{2,}(\/\S*)?$/i.test(text.trim()) ? 'https://' + text.trim() : '');
        if (!url) return '';
        try {
            const parsed = new URL(url);
            return parsed.hostname && !parsed.username && !parsed.password ? parsed.href : '';
        } catch (_) { return ''; }
    }

    function fileSize(bytes) {
        if (bytes < 1024) return `${bytes} B`;
        const unit = Math.min(3, Math.floor(Math.log(bytes) / Math.log(1024)));
        return `${+(bytes / 1024 ** unit).toFixed(1)} ${['B', 'KB', 'MB', 'GB'][unit]}`;
    }

    async function image(id, index, large, alt) {
        const src = await call('thumb', { id, index, large });
        if (!src?.startsWith('data:image/jpeg;base64,')) throw new Error('图片预览失败');
        const img = el('img', large ? 'library-picture' : 'library-thumbnail');
        img.alt = alt;
        img.src = src;
        await img.decode();
        return img;
    }

    function attachments(root, e) {
        const id = e.id;
        const files = group('');
        const photos = [];
        e.files.forEach((file, index) => {
            const args = { id, index };
            const open = () => isImage(file) ? go('libraryImage', args) : call('file', { ...args, share: false });
            const share = btn('分享附件', () => call('file', { ...args, share: true }), 'share', 'icon');
            const item = row(file.name, fileSize(file.size), null, open);
            if (isImage(file)) photos.push({ item, index });
            files.append(el('div', 'library-paired', item, share));
        });
        // Decode one thumbnail at a time. A failed thumbnail must not disable open or share.
        B.run(async () => {
            for (const { item, index } of photos) {
                if (root.signal.aborted || expired(e)) return;
                try {
                    const thumb = await image(id, index, false, '');
                    if (!root.contains(item)) return;
                    item.prepend(thumb);
                } catch (_) { /* The large preview also offers Android's file viewer. */ }
            }
        });
        return files;
    }

    B.page('libraryImage', '图片预览', async (root, { id, index }) => {
        const guard = protection(root);
        const e = byId(id);
        const view = el('div', 'library-preview');
        function unavailable() {
            root.actions();
            root.replaceChildren(B.hint('已删除或过期'));
            guard.release();
        }
        if (expired(e)) return unavailable();
        const protectedWindow = await guard.watch(e, unavailable);
        if (root.signal.aborted || expired(e)) return;
        if (B.native && e.hidden && !protectedWindow) {
            root.replaceChildren(B.hint('无法开启屏幕保护'));
            guard.release();
            return;
        }
        root.onResume = root.onUpdate = () => {
            const latest = byId(id);
            if (expired(latest)) unavailable();
            else if (latest.hidden) guard.protect();
        };
        root.actions(btn('分享附件', () => call('file', { id, index, share: true }), 'share', 'icon'));
        root.replaceChildren(view, B.actions(btn('用其他应用打开', () => call('file', { id, index, share: false }), 'expand')));
        B.busy(view);
        try {
            const img = await image(id, index, true, e.files?.[index]?.name || '图片预览');
            if (!root.signal.aborted && root.contains(view)) view.replaceChildren(img);
        } catch (_) {
            if (!root.signal.aborted && root.contains(view)) view.replaceChildren(B.hint('图片预览失败'));
        }
    });

    function related(e) {
        const records = B.state.entries.filter(other => !expired(other) && (other.id === e.parent || other.parent === e.id));
        const tasks = B.state.todos.filter(t => t.source === e.id);
        if (!records.length && !tasks.length) return null;
        return group('',
            ...records.map(other => row(other.id === e.parent ? '原文' : '后续记录', heading(other), null,
                () => go('detail', { id: other.id }))),
            ...tasks.map(t => row(t.title, status(t), null, () => go('edit', { id: t.id })))
        );
    }

    async function closingLine(e) {
        const day = e.day;
        const sky = B.state.skies[day];
        if (sky?.last && sky.last !== e.text && !await B.confirm('替换今天的收尾？', '之前的收尾句会被覆盖。', '替换')) return;
        if (day !== B.state.today) return toast('日期已变更');
        await call('sky', { day, morning: sky?.morning ?? null, evening: sky?.evening ?? null, last: e.text });
        await B.refresh();
        toast('已放到今天结尾');
    }

    function actions(e) {
        if (e.hidden) return null;
        const title = heading(e);
        const url = link(e.text);
        const compose = text => B.compose({ text, parent: e.id, plain: true });
        const buttons = [
            btn('转为事项', () => go('edit', { source: e.id, title }), 'plus'),
            btn('存入日历', () => go('calendar', { title }), 'calendar'),
            btn('追加', () => compose(''), 'pen')
        ];
        if (url) buttons.unshift(btn('打开链接', () => call('link', { url }), 'link'));
        if (e.text.trim()) {
            buttons.push(btn('改写副本', () => compose(e.text), '', 'bare'));
            if (e.day === B.state.today && e.text.length <= 300) {
                buttons.push(btn('用作收尾', () => closingLine(e), '', 'bare'));
            }
            if (!e.sensitive) buttons.push(btn('问模型', () => B.ask(e), '', 'bare'));
        }
        return B.actions(...buttons);
    }

    B.page('detail', '记录', async (root, { id }) => {
        const guard = protection(root);
        let snapshot, editAt, editing = false, saving = false, revision = 0;

        function unavailable(message = '已删除或过期', retry = false) {
            ++revision;
            editing = false;
            root.onBack = null;
            root.setTitle('记录');
            root.actions();
            root.replaceChildren(retry ? row(message, '', btn('重试', load, 'refresh', 'icon')) : B.hint(message));
            guard.release();
        }

        async function load() {
            if (root.signal.aborted || editing || saving) return;
            snapshot = B.state;
            editAt = lastEdit;
            const summary = byId(id);
            if (expired(summary)) return unavailable();
            const ticket = ++revision;
            const protectedWindow = await guard.watch(summary, unavailable);
            if (root.signal.aborted || ticket !== revision) return;
            if (B.native && summary.hidden && !protectedWindow) return unavailable('无法开启屏幕保护', true);
            let e;
            try {
                e = await call('entry', { id });
            } catch (error) {
                if (!root.signal.aborted && ticket === revision) unavailable(error.message || '读取失败', true);
                return;
            }
            if (root.signal.aborted || ticket !== revision) return;
            if (expired(e)) return unavailable();
            if (e.hidden && !summary.hidden) {
                const protectedEntry = await guard.watch(e, unavailable);
                if (root.signal.aborted || ticket !== revision) return;
                if (B.native && !protectedEntry) return unavailable('无法开启屏幕保护', true);
            }
            read(e);
        }

        function read(e) {
            if (expired(e)) return unavailable();
            editing = false;
            root.onBack = null;
            guard.watch(e, unavailable);
            root.setTitle(topicLabel(e.topic));
            const tools = [btn('编辑', () => edit(e), 'pen', 'icon')];
            if (e.text) tools.unshift(btn('复制', async () => {
                await call('copy', { text: e.text, hidden: e.hidden });
                toast('已复制');
            }, 'copy', 'icon'));
            root.actions(...tools);
            const stamp = [B.day(new Date(e.time)), B.time(e.time)];
            if (e.expires) stamp.push(`${B.time(e.expires)} 后清除`);
            else if (e.hidden) stamp.push('私密');
            root.replaceChildren(el('article', 'library-reading',
                el('time', 'library-stamp', stamp.join(' · ')),
                e.tag && el('p', 'library-tag', e.tag),
                e.text && el('div', e.topic === 'TECH' ? 'library-text library-code' : 'library-text', e.text),
                e.files.length ? attachments(root, e) : null,
                actions(e), related(e)
            ));
            if (!e.hidden && !e.expires) guard.release();
        }

        function edit(e) {
            ++revision;
            editing = true;
            const scroll = root.scrollTop;
            let hidden = e.hidden || !!e.expires;
            const save = btn('保存', () => submit(false), 'check', 'icon');
            const body = field('正文', e.text, {
                type: 'textarea', rows: 8, maxLength: 300000, autocomplete: 'off',
                onInput: value => { save.disabled = !e.files.length && !/\S/.test(value); }
            });
            const tag = field('课程、项目或出处', e.tag, { maxLength: 120, autocomplete: 'off' });
            const privacy = el('div', 'library-privacy');
            const choices = B.state.topics.filter(t => t.name !== 'WORDS').map(t => [t.name, t.label]);
            const topic = B.select('主题', e.topic, choices, next => {
                if (['PRIVATE', 'DIARY', 'CHAT'].includes(next)) {
                    hidden = true;
                    guard.protect();
                }
                showPrivacy();
            });
            const form = el('div', 'library-edit', body, tag, topic, privacy,
                B.actions(btn('删除记录', () => submit(true), 'trash', 'danger')));
            function showPrivacy() {
                const locked = topic.input.value === 'PRIVATE' || !!e.expires;
                const toggle = B.toggle('私密记录', hidden, value => {
                    hidden = locked || value;
                    if (hidden) guard.protect();
                }, locked ? '这条记录只能私密保存' : '隐藏预览，不进入普通搜索和模型请求');
                if (locked) {
                    toggle.setAttribute('aria-disabled', 'true');
                    toggle.input.disabled = true;
                }
                privacy.replaceChildren(toggle);
            }
            showPrivacy();
            root.setTitle('编辑记录');
            root.actions(save);
            root.replaceChildren(form);
            root.scrollTop = 0;
            root.onBack = () => {
                if (!saving) B.run(async () => {
                    const changed = e.text !== body.input.value || e.tag !== tag.input.value ||
                        e.topic !== topic.input.value || e.hidden !== hidden;
                    if (changed && !await B.confirm('放弃修改？', '这次编辑尚未保存。', '放弃', true)) return;
                    if (!root.isCurrent() || !editing || saving) return;
                    read(e);
                    root.scrollTop = scroll;
                    if (snapshot !== B.state || editAt !== lastEdit) await load();
                });
                return true;
            };

            async function submit(remove) {
                if (saving || !editing || expired(e)) return;
                saving = true;
                form.inert = true;
                try {
                    if (remove && !await B.confirm('删除这条记录和附件？', '已创建的事项和后续记录仍会保留。', '删除', true)) return;
                    if (!root.isCurrent() || !editing || expired(e)) return;
                    if (remove) await call('removeEntry', { id });
                    else await call('updateEntry', {
                        id, text: body.input.value, topic: topic.input.value, tag: tag.input.value.trim(), hidden
                    });
                    ++lastEdit;
                    editing = false;
                    if (remove && root.isCurrent()) {
                        root.onBack = null;
                        B.back();
                    }
                    await B.refresh();
                } finally {
                    saving = false;
                    form.inert = false;
                    if (!remove && !editing && !root.signal.aborted) {
                        await load();
                        root.scrollTop = scroll;
                    }
                }
            }
        }

        root.onResume = root.onUpdate = () => {
            if (expired(byId(id))) unavailable();
            else if (snapshot !== B.state || editAt !== lastEdit) return load();
        };
        B.busy(root);
        await load();
    });
})();
