// Playwright add_init_script only. One page, synthetic data, no storage or network.
(function () {
    'use strict';
    if (window.JournalHost || (window.top && window.top !== window)) return;

    const pad = n => String(n).padStart(2, '0');
    const day = d => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
    const time = d => `${pad(d.getHours())}:${pad(d.getMinutes())}`;
    const fail = message => { throw new Error(message); };
    const zone = Intl.DateTimeFormat().resolvedOptions().timeZone;
    const topics = Object.entries({
        WORDS: '简写事项', LINK: '链接与入口', TECH: '技术与工具', STUDY: '学习与考试',
        DIARY: '心情与关系', BOOK: '阅读与创作', LIFE: '生活与健康', PRIVATE: '凭证与身份',
        OTHER: '随记', CHAT: '聊天与草稿', CAMPUS: '校园与项目', QUESTION: '问题'
    }).map(([name, label]) => ({ name, label }));
    const hints = { 快递: '取快递', 电话: '给家里打电话', 洗: '洗澡', 睡: '早点睡', 吃: '吃饭', 印: '打印资料', 学: '学习', 药: '吃药', 电: '充电', 回: '回消息' };
    const entries = new Map(), todos = [], pending = new Map(), words = new Map();
    const skies = Object.create(null), processed = new Set(), files = new Map();
    const alerts = { permission: false, enabled: false, ongoing: false, reminders: true,
        todayBlocked: false, dueBlocked: false, exact: false, onLockScreen: false };
    let sequence = 0, composer = null, hour = 0; // Tests start on the browser's civil date, even before 04:00.

    function journalDay(ms = Date.now()) {
        const d = new Date(ms);
        if (d.getHours() < hour) d.setDate(d.getDate() - 1);
        return day(d);
    }

    function sensitive(text) {
        return /(?:密码|密钥|验证码|取件码|提取码|口令|身份证|手机号|卡密|学号|银行卡|password|secret|token|api[ _-]?key|bearer)[\s:：=是为]*\S|^\d{4,9}$|\d[\d -]{9,}[\dx]|[\w.+-]+@[\w.-]+\.[a-z]{2,}|(?:sk|pk|ghp|gho|github_pat|AKIA)[-_]?[\w-]{12,}|[a-z0-9_-]{32,}/i.test(text.trim());
    }

    function classify(text) {
        if (sensitive(text)) return 'PRIVATE';
        if (/^(?:https?:\/\/|#小程序|[\w.-]+\.[a-z]{2,}(?:\/|$))/i.test(text)) return 'LINK';
        if (/心情|日记|难过|开心|焦虑|失眠/.test(text)) return 'DIARY';
        if (/考试|作业|课程|课件|复习|论文/.test(text)) return 'STUDY';
        if (/会议|项目|面试|社团|学院|报名/.test(text)) return 'CAMPUS';
        if (/代码|软件|模型|技术|接口|程序|https?:|github|python|android/i.test(text)) return 'TECH';
        if (/阅读|摘录|读书|《|写作|文章/.test(text)) return 'BOOK';
        if (/快递|吃饭|生活|健康|旅行|天气/.test(text)) return 'LIFE';
        if (/聊天记录|回复|准备发|对话/.test(text)) return 'CHAT';
        return /[?？]|怎么|为什么|如何/.test(text) ? 'QUESTION' : 'OTHER';
    }

    function splitTerms(text) {
        const value = text.trim();
        if (!value || value.length > 160 || /[\r\n]/.test(value)) return null;
        const parts = value.split(/[ \t、，,；;]+/);
        if (parts.length > 32 || parts.some(t => !/^\p{Script=Han}{1,2}$/u.test(t))) return null;
        if (parts.some(t => t.length > 1 && !words.has(t) && !hints[t] && /我|你|他|她|说|问|已经|了|吗|呢|今天|明天|昨天|正在|刚才|好的|谢谢|你好|再见/.test(t))) return null;
        if (parts.length > 1 && parts.some(t => /^[我你他她说问是在和的还要去请了吗也]$/.test(t))) return null;
        return parts;
    }

    function entry(id) {
        const e = entries.get(id);
        if (!e || (e.expires && e.expires <= Date.now())) fail('记录已删除或到期');
        return e;
    }

    function entryView(e, full = false) {
        const reveal = full || !e.hidden;
        const text = !reveal ? '' : full ? e.text : e.text.slice(0, 300);
        return { ...e, text, files: reveal ? e.files : [], tag: reveal ? e.tag : '',
            sensitive: full && sensitive(e.text), truncated: reveal && text.length < e.text.length,
            hasLink: reveal && /https?:\/\//i.test(e.text) };
    }

    function addEntry(text, fields = {}) {
        const id = ++sequence;
        entries.set(id, { id, day: journalDay(), time: Date.now(), text, topic: 'OTHER', tag: '',
            hidden: false, expires: null, parent: null, files: [], ...fields });
    }

    function task(id) {
        return todos.find(t => t.id === id) || fail('事项已删除');
    }

    function saveTodo({ id, title, must, due = null, word = null, source = null }) {
        if (!title.trim() || title.length > 500 || sensitive(title)) fail('请填写不含凭证的事项');
        if (source != null) entry(source);
        const date = journalDay(due ?? Date.now());
        if (id != null) {
            const t = task(id);
            if (t.due !== due) t.day = date;
            Object.assign(t, { title: title.trim(), must, due });
        } else {
            todos.push({ id: ++sequence, title: title.trim(), day: date, must, due, source, word, done: false, archived: false });
        }
    }

    function fromWord(token, title) {
        const index = todos.findIndex(t => t.word === token && t.title === title && !t.done && !t.archived &&
            (t.day === journalDay() || t.due > Date.now()));
        if (index < 0) {
            saveTodo({ title, word: token, must: token !== '洗' && token !== '睡' });
            return null;
        }
        todos.unshift(...todos.splice(index, 1));
        return todos[0].id;
    }

    function capture(p) {
        const text = p.text || '';
        const receipt = { ask: [], original: false, counted: 0, reused: null };
        const hidden = !!p.privateEntry || (p.parent != null && entry(p.parent).hidden);
        if (!hidden && sensitive(text)) return { sensitive: true };
        if (p.op && processed.has(p.op)) return receipt;
        const attachments = (p.files || []).map(key => files.get(key) || fail('附件授权已失效，请重新选择'));
        if (!text.trim() && !attachments.length) fail('还没有输入内容');
        if (text.length > 300000) fail('文字过长，请分段或作为附件保存');
        if (p.temporary && (!hidden || attachments.length)) fail('临时记录须私密且不含附件');
        const terms = !p.plain && !hidden && !attachments.length && p.parent == null && splitTerms(text);
        if (!terms) {
            const topic = classify(text.trim());
            addEntry(text, { topic, hidden: hidden || topic === 'DIARY' || topic === 'CHAT',
                files: attachments, expires: p.temporary ? Date.now() + 1800000 : null, parent: p.parent ?? null });
            receipt.original = true;
        } else {
            for (const token of new Set(terms)) {
                const n = terms.filter(t => t === token).length;
                const known = words.get(token);
                if (!known) {
                    if (!pending.has(token)) {
                        pending.set(token, { token, amount: 0, draft: hints[token] || '', onlyCount: false });
                        receipt.ask.push(token);
                    }
                    pending.get(token).amount += n;
                } else if (known.title == null) {
                    known.count += n;
                    receipt.counted += n;
                } else receipt.reused = fromWord(token, known.title) ?? receipt.reused;
            }
        }
        if (p.op) processed.add(p.op);
        if (composer?.op === p.op) composer = null;
        for (const id of p.files || []) files.delete(id);
        return receipt;
    }

    function journal(method, p) {
        const { id, token, text } = p;
        switch (method) {
            case 'draftInput': composer = p; break;
            case 'resumeInput': return composer;
            case 'share': return null;
            case 'refresh': return { today: journalDay(), hour, topics, skies, todos,
                entries: [...entries.values()].map(e => entryView(e)), words: [...words.values()], pending: [...pending.values()] };
            case 'capture': return capture(p);
            case 'entry': return entryView(entry(id), true);
            case 'search': {
                const query = p.query.trim().toLowerCase();
                if (!query) fail('请输入关键词');
                const results = [];
                for (const e of entries.values()) {
                    if (e.hidden) continue;
                    const i = e.text.toLowerCase().indexOf(query);
                    if (i < 0) continue;
                    const start = Math.max(0, i - 28);
                    results.push({ id: e.id, snippet: (start ? '…' : '') + e.text.slice(start, start + 100) });
                }
                return results;
            }
            case 'updateEntry': {
                const original = entry(id);
                if (!text.trim() && !original.files.length) fail('请检查记录长度');
                if (!p.hidden && (sensitive(text) || sensitive(p.tag || '') || p.topic === 'PRIVATE')) fail('疑似敏感记录只能私密保存');
                Object.assign(original, { text, tag: p.tag || '', topic: p.topic, hidden: !!p.hidden });
                break;
            }
            case 'removeEntry':
                entry(id);
                entries.delete(id);
                for (const e of entries.values()) if (e.parent === id) e.parent = null;
                for (const t of todos) if (t.source === id) t.source = null;
                break;
            case 'saveTodo': saveTodo(p); break;
            case 'done': task(id).done = p.done; break;
            case 'deleteTask': todos.splice(todos.indexOf(task(id)), 1); break;
            case 'carry': {
                const t = task(id);
                if (!t.done && !t.archived) {
                    t.archived = true;
                    if (p.forward) saveTodo({ ...t, id: null, due: null });
                }
                break;
            }
            case 'draft':
                if (pending.has(token) && !sensitive(p.title || '')) Object.assign(pending.get(token), { draft: p.title || '', onlyCount: !!p.onlyCount });
                break;
            case 'resolve':
                for (const item of p.values) {
                    const term = pending.get(item.token);
                    const title = item.onlyCount ? null : (item.title || '').trim();
                    if (!term || title === '') continue;
                    if (title) fromWord(item.token, title);
                    words.set(item.token, { token: item.token, title, count: title ? 0 : term.amount });
                    pending.delete(item.token);
                }
                break;
            case 'keep': {
                const term = pending.get(token);
                if (term) addEntry(term.amount > 1 ? `${token} × ${term.amount}` : token);
                pending.delete(token);
                break;
            }
            case 'changeWord':
                if (p.forget) words.delete(token);
                else if (words.has(token)) {
                    if (!p.onlyCount && (!p.title.trim() || sensitive(p.title))) fail('请填写不含凭证的事项');
                    words.get(token).title = p.onlyCount ? null : p.title.trim();
                }
                break;
            case 'sky':
                if (sensitive(p.last || '')) fail('请勿在收尾句中放入凭证');
                skies[p.day] = { morning: p.morning ?? null, evening: p.evening ?? null, last: p.last || '' };
                break;
            case 'hour':
                if (!Number.isInteger(p.hour) || p.hour < 0 || p.hour > 23) fail('换日时间无效');
                hour = p.hour;
                break;
            case 'reflection':
                if (!text.trim() || sensitive(text)) fail('请检查回顾内容');
                addEntry(text, { day: p.day, topic: 'DIARY', hidden: true, tag: `${journalDay()} 的回顾` });
                break;
            default: fail('不支持此操作');
        }
        return true;
    }

    const events = new Map(), drafts = new Map();
    const access = { read: true, write: true, error: null, calendars: [{ id: '1', label: '日常 · 本机', writable: true }] };
    const local = (date, clock) => new Date(`${date}T${clock}:00`);
    const midnight = date => Date.parse(`${date}T00:00:00Z`);
    const utcDay = ms => new Date(ms).toISOString().slice(0, 10);
    function describe(d) {
        const start = new Date(d.begin), end = new Date(d.end);
        return { revision: d.revision, allDay: d.allDay, valid: d.end > d.begin,
            startDay: d.allDay ? utcDay(d.begin) : day(start), endDay: d.allDay ? utcDay(d.end - 1) : day(end),
            startTime: d.allDay ? '00:00' : time(start), endTime: d.allDay ? '00:00' : time(end),
            startZone: d.allDay ? 'UTC' : zone, endZone: d.allDay ? 'UTC' : zone };
    }

    function changeTime(d, field, value) {
        const t = describe(d);
        if (field === 'allDay') {
            if (value && !d.allDay) {
                d.backup = { begin: d.begin, end: d.end };
                d.begin = midnight(t.startDay);
                d.end = midnight(day(new Date(d.end - 1))) + 86400000;
            } else if (!value && d.allDay) {
                d.begin = d.backup?.begin ?? +local(t.startDay, '09:00');
                d.end = d.backup?.end ?? +local(t.endDay, '10:00');
            }
            d.allDay = value;
        } else {
            if (!['startDay', 'endDay', 'startTime', 'endTime'].includes(field)) fail('请选择日期或时间');
            t[field] = value;
            const start = field.startsWith('start');
            const date = start ? t.startDay : t.endDay, clock = start ? t.startTime : t.endTime;
            const ms = d.allDay ? midnight(date) + (start ? 0 : 86400000) : +local(date, clock);
            if (!Number.isFinite(ms)) fail('请选择有效的日期和时间');
            if (start && t.valid) d.end += ms - d.begin;
            d[start ? 'begin' : 'end'] = ms;
            d.backup = null;
        }
        d.revision++;
        return describe(d);
    }

    function calendar(method, p) {
        if (method === 'calendar.status') return access;
        if (method === 'calendar.system') return true;
        if (method === 'calendar.close') { drafts.delete(p.token); return null; }
        if (method === 'calendar.list') {
            const items = [];
            for (const e of events.values()) {
                const t = describe(e);
                if (p.day < t.startDay || p.day > t.endDay || (!t.allDay && p.day === t.endDay && t.endTime === '00:00')) continue;
                items.push({ id: e.id, begin: e.begin, title: e.title, calendarId: '1',
                    interval: t.allDay ? '全天' : `${t.startTime} – ${t.endTime}` });
            }
            return { ...access, zone, items: items.sort((a, b) => a.begin - b.begin) };
        }
        if (method === 'calendar.open') {
            const existing = p.item && events.get(p.item.id);
            if (p.item && (!existing || existing.begin !== p.item.begin)) fail('日程已变更，请刷新后再试');
            const token = `draft-${++sequence}`;
            const begin = p.start ?? +local(p.day, p.day === day(new Date()) ? time(new Date()) : '09:00');
            const d = { begin, end: begin + 3600000, allDay: false, title: '', location: '', description: '', ...existing, revision: 0 };
            drafts.set(token, d);
            return { token, access, existing: !!existing, reason: null, calendarId: '1', times: describe(d),
                title: d.title, location: d.location, description: d.description };
        }
        const d = drafts.get(p.token) || fail('此草稿已关闭，请重新打开日历');
        if (p.revision !== d.revision) fail('时间已更新，请核对后重试');
        if (method === 'calendar.change') return changeTime(d, p.field, p.value);
        if (p.confirmed !== true || p.calendarId !== '1') fail('请先确认本次操作');
        if (method === 'calendar.delete') {
            if (!events.delete(d.id)) fail('日程已删除');
        } else if (method === 'calendar.save') {
            if (!p.title?.trim() || d.end <= d.begin) fail('请检查日程标题和起止时间');
            const id = d.id || String(++sequence);
            events.set(id, { id, begin: d.begin, end: d.end, allDay: d.allDay, title: p.title,
                location: p.location || '', description: p.description || '' });
        } else fail('不支持此日历操作');
        drafts.delete(p.token);
        return method === 'calendar.save' ? { day: describe(d).startDay } : {};
    }

    function route(method, p) {
        for (const e of entries.values()) if (e.expires && e.expires <= Date.now()) entries.delete(e.id);
        if (method.startsWith('calendar.')) return calendar(method, p);
        switch (method) {
            case 'ready': return 'browser-fixture';
            case 'tone': case 'guard': case 'haptic': return true;
            case 'copy': case 'link': case 'file': return null;
            case 'pick': {
                const id = `file-${++sequence}`, name = p.images ? '样张.jpg' : '阅读提纲.txt';
                files.set(id, { name, mime: p.images ? 'image/jpeg' : 'text/plain', size: 1024 });
                return [{ id, name }];
            }
            case 'unpick': files.delete(p.id); return true;
            case 'thumb': {
                if (entry(p.id).files[p.index]?.mime !== 'image/jpeg') fail('此附件不支持图片预览');
                const canvas = document.createElement('canvas');
                canvas.width = 360;
                canvas.height = 240;
                const ctx = canvas.getContext('2d');
                ctx.fillStyle = '#eee8d7';
                ctx.fillRect(0, 0, 360, 240);
                ctx.fillStyle = '#517b72';
                ctx.beginPath();
                ctx.arc(180, 120, 62, 0, Math.PI * 2);
                ctx.fill();
                return canvas.toDataURL('image/jpeg');
            }
            case 'permission':
                if (p.kind === 'alerts') alerts.permission = alerts.enabled = true;
                return true;
            case 'system':
                if (p.kind === 'exact') alerts.exact = true;
                if (p.kind === 'alerts') alerts.permission = alerts.enabled = true;
                setTimeout(() => window.B?.event?.('resume'), 25);
                return true;
            case 'alerts.set': {
                const keys = Object.keys(p), key = keys[0];
                if (keys.length !== 1 || !['ongoing', 'reminders', 'onLockScreen'].includes(key) || typeof p[key] !== 'boolean') fail('通知设置无效');
                alerts[key] = p[key];
                return alerts;
            }
            case 'alerts.status': case 'alerts.refresh': return alerts;
            case 'model.status': case 'model.disable': case 'model.delete':
                return { configured: false, enabled: false, address: '', model: '' };
            case 'model.cancel': return false;
            case 'model.suggest': return {};
            case 'model.list': case 'model.test': case 'model.ask': case 'model.save': fail('浏览器测试未连接模型服务'); break;
            default: return journal(method, p);
        }
    }

    const mutations = new Set(['capture', 'saveTodo', 'done', 'carry', 'deleteTask', 'changeWord',
        'draft', 'keep', 'resolve', 'sky', 'hour', 'reflection', 'updateEntry', 'removeEntry']);
    window.JournalHost = {
        postMessage(raw) {
            let request;
            try { request = JSON.parse(raw); } catch (_) { return; }
            if (!request || !Number.isInteger(request.id) || request.id < 1) return;
            const { id, method, args } = request;
            setTimeout(() => {
                let reply;
                try { reply = { id, value: route(method, args || {}) }; }
                catch (error) { reply = { id, error: error.message || '模拟操作失败' }; }
                window.JournalHost.onmessage({ data: JSON.stringify(reply) });
                if (!reply.error && !reply.value?.sensitive && mutations.has(method)) window.B?.event?.('changed');
            }, 10);
        }
    };
})();
