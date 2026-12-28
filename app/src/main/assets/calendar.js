(function () {
    'use strict';

    const { el, btn, field, group, row, toggle, call, toast, confirm } = window.B;
    const B = window.B;

    function mark(node, name) {
        node.dataset.cal = name;
        return node;
    }

    function adjacent(day, delta) {
        // Step by civil date without letting DST or the WebView's timezone move midnight.
        const date = new Date(day + 'T00:00:00Z');
        date.setUTCDate(date.getUTCDate() + delta);
        if (date.getUTCFullYear() < 1 || date.getUTCFullYear() > 9999) return day;
        return date.toISOString().slice(0, 10);
    }

    function durationText(t) {
        if (t.allDay) return (t.startDay === t.endDay ? t.startDay : `${t.startDay} 至 ${t.endDay}`) + ' 全天';
        const end = t.startDay === t.endDay ? t.endTime : t.endDay + ' ' + t.endTime;
        if (t.startZone === t.endZone) return `${t.startDay} ${t.startTime} – ${end} · ${t.startZone}`;
        return `${t.startDay} ${t.startTime} ${t.startZone} 至 ${t.endDay} ${t.endTime} ${t.endZone}`;
    }

    B.page('calendar', '日历', async (root, params = {}) => {
        let day = params.day || B.day();
        let draft = null;
        let editing = false;
        let locked = false;
        let resumePending = false;
        let generation = 0;
        let fromRecord = params.title != null;
        let systemOpened = false;
        let timeFields;
        let pendingAllDay = null;

        const alive = () => !root.signal.aborted;
        const close = token => call('calendar.close', { token }).catch(() => {});
        function release() {
            if (draft) close(draft.token);
            draft = null;
            timeFields = null;
            systemOpened = false;
            pendingAllDay = null;
        }
        root.signal.addEventListener('abort', release, { once: true });

        async function exclusive(operation) {
            if (locked || !alive()) return;
            locked = true;
            try {
                await operation();
            } catch (e) {
                if (alive()) toast(e.message || '日历操作未完成');
            } finally {
                locked = false;
                if (pendingAllDay !== null) {
                    const next = pendingAllDay;
                    pendingAllDay = null;
                    if (alive() && editing && draft && next !== draft.times.allDay) {
                        return setTime('allDay', next);
                    }
                }
                if (resumePending && alive()) {
                    resumePending = false;
                    B.run(resume);
                }
            }
        }

        async function resume() {
            if (!alive()) return;
            if (locked) {
                resumePending = true;
                return;
            }
            if (systemOpened) {
                systemOpened = false;
                if (draft?.existing && !draft.dirty) {
                    release();
                    return showDay(day);
                }
            }
            if (!editing) return showDay(day);
            const current = draft;
            const stamp = ++generation;
            const status = await call('calendar.status');
            if (!alive() || stamp !== generation || current !== draft || !editing) return;
            if (locked) {
                resumePending = true;
                return;
            }
            if (current.existing && !status.read) {
                release();
                return showDay(day);
            }
            if (JSON.stringify(current.access) !== JSON.stringify(status)) {
                current.access = status;
                renderEditor();
            }
        }

        root.onResume = resume;
        root.onBack = () => {
            if (locked) return true;
            if (editing) {
                if (!draft.dirty) {
                    release();
                    if (fromRecord) return false;
                }
                fromRecord = false;
                B.run(() => showDay(day));
                return true;
            }
            if (!draft) return false;
            exclusive(async () => {
                if (await confirm('放弃未保存的日程？', '离开日历会丢弃本次修改。', '放弃', true) && alive()) {
                    release();
                    B.back();
                }
            });
            return true;
        };

        function permissionInfo(status) {
            if (status.error) {
                return row(status.error, '', btn('重试', resume, 'refresh', 'icon'));
            }
            if (!status.read || !status.write) {
                const message = status.read ? '当前只能读取日历' : '授权后可查看和保存系统日程';
                const grant = mark(btn('授权访问', () => exclusive(async () => {
                    try {
                        await call('permission', { kind: 'calendar' });
                    } finally {
                        resumePending = true;
                    }
                }), 'check', 'primary'), 'grant');
                const settings = btn('应用设置', () => call('system', { kind: 'app' }), 'settings', 'icon');
                return group('', B.hint(message), B.actions(grant, settings));
            }
            if (!status.calendars.length) return B.hint('没有可见日历，请在系统日历中启用账户。');
            if (!status.calendars.some(c => c.writable)) return B.hint('没有可写日历，请在系统日历中添加账户。');
            return null;
        }

        async function showDay(target) {
            if (!alive()) return;
            const stamp = ++generation;
            day = target;
            editing = false;
            timeFields = null;
            root.setTitle('日历');
            const create = mark(btn('新建日程', () => open(), 'plus', 'icon'), 'new');
            if (day === B.day()) root.actions(create);
            else root.actions(btn('今天', () => !locked && showDay(B.day()), 'calendar', 'icon'), create);
            const date = field('日期', day, { type: 'date', required: true });
            mark(date.input, 'day').addEventListener('change', () => {
                if (!date.input.value || locked) date.input.value = day;
                else B.run(() => showDay(date.input.value));
            });
            const nav = el('div', 'cal-navigation',
                mark(btn('前一天', () => !locked && showDay(adjacent(day, -1)), 'left', 'icon'), 'prev'),
                date,
                mark(btn('后一天', () => !locked && showDay(adjacent(day, 1)), 'right', 'icon'), 'next'));
            const agenda = el('div', 'cal-agenda');
            root.replaceChildren(nav, agenda);
            B.busy(agenda);
            let result;
            try {
                result = await call('calendar.list', { day });
            } catch (e) {
                result = { error: e.message || '无法读取日历', calendars: [], items: [] };
            }
            if (!alive() || stamp !== generation) return;
            if (result.read === false && draft?.existing) release();
            if (draft && !result.error) {
                const { read, write, calendars, error } = result;
                draft.access = { read, write, calendars, error };
            }
            const names = new Map(result.calendars.map(c => [c.id, c.label]));
            const rows = [];
            if (draft) {
                rows.push(mark(row('继续编辑', draft.title || '未命名日程', null, () => {
                    if (locked) return;
                    renderEditor();
                }), 'continue'));
            }
            const permission = permissionInfo(result);
            if (permission) rows.push(permission);
            if (!result.read || result.error || !result.calendars.length) {
                rows.push(btn('打开系统日历', () => call('calendar.system', { day }), 'calendar'));
            } else if (!result.items.length) {
                rows.push(B.hint('当天没有日程'));
            }
            for (const item of result.items) {
                rows.push(mark(row(item.title, `${item.interval} · ${names.get(item.calendarId) || '日历'}`,
                    null, () => open(item)), 'event'));
            }
            agenda.replaceChildren(...rows);
        }

        function open(item = null, seed = null) {
            return exclusive(async () => {
                if (draft) {
                    if ((!item && !draft.existing) || (item && item.id === draft.item?.id && item.begin === draft.item.begin)) {
                        renderEditor();
                        return;
                    }
                    if (!await confirm('放弃未保存的日程？', '打开其他日程会丢弃本次修改。', '放弃', true)) return;
                }
                if (!alive()) return;
                const data = await call('calendar.open', { day, item, start: seed?.start ?? null });
                if (!alive()) {
                    close(data.token);
                    return;
                }
                release();
                draft = { ...data, item, originalTitle: data.title, title: seed?.title ?? data.title, dirty: false };
                renderEditor();
            });
        }

        function timeInputs() {
            const t = draft.times;
            const fields = [];
            for (const [key, label] of [['start', '开始'], ['end', '结束']]) {
                const controls = [];
                for (const suffix of (t.allDay ? ['Day'] : ['Day', 'Time'])) {
                    const name = key + suffix;
                    const date = suffix === 'Day';
                    const control = field(label + (date ? '日期' : '时间'), t[name], {
                        type: date ? 'date' : 'time', required: true
                    });
                    mark(control.input, name).addEventListener('change', () => {
                        if (!control.input.value || locked) control.input.value = t[name];
                        else setTime(name, control.input.value);
                    });
                    controls.push(control);
                }
                fields.push(el('div', t.allDay ? '' : 'cal-time', controls));
            }
            if (!t.allDay) {
                fields.push(B.hint(t.startZone === t.endZone ? `时区 ${t.startZone}` : `开始 ${t.startZone} · 结束 ${t.endZone}`));
            }
            if (!t.valid) fields.push(B.hint('结束时间须晚于开始时间。'));
            timeFields.replaceChildren(...fields);
        }

        function setTime(key, value) {
            if (locked) {
                if (key === 'allDay') pendingAllDay = value;
                return;
            }
            return exclusive(async () => {
                const d = draft;
                try {
                    const times = await call('calendar.change', { token: d.token, revision: d.times.revision, field: key, value });
                    if (!alive() || d !== draft) return;
                    d.times = times;
                    d.dirty = true;
                    timeInputs();
                } catch (e) {
                    if (alive()) {
                        pendingAllDay = null;
                        renderEditor();
                        resumePending = true;
                    }
                    throw e;
                }
            });
        }

        function renderEditor() {
            generation++;
            editing = true;
            const d = draft;
            const access = d.access;
            const calendars = access.calendars.filter(c => c.writable);
            if (!d.existing && !d.calendarId && calendars.length) d.calendarId = calendars[0].id;
            const target = access.calendars.find(c => c.id === d.calendarId);
            const writable = access.write && target?.writable && !d.reason;
            const editable = !d.existing || writable;
            const body = el('div', 'cal-editor');
            root.setTitle(!d.existing ? '新建日程' : editable ? '编辑日程' : '日程详情');
            if (writable) root.actions(mark(btn('保存日程', () => commit('save'), 'check', 'icon'), 'save'));
            else root.actions();

            const info = permissionInfo(access);
            if (info) body.append(info);
            if (d.existing) {
                body.append(row(target?.label || '原日历已不可用', d.reason || ''));
            } else if (access.write && calendars.length) {
                const options = calendars.map(c => [c.id, c.label]);
                if (!target?.writable) options.unshift(['', '请选择可写日历']);
                const select = B.select('日历', target?.writable ? d.calendarId : '', options, value => {
                    if (locked || !value) {
                        select.input.value = target?.writable ? d.calendarId : '';
                        return;
                    }
                    d.calendarId = value;
                    d.dirty = true;
                    renderEditor();
                });
                mark(select.input, 'calendar');
                body.append(select);
            }
            const input = (label, key, opts = {}) => {
                const control = field(label, d[key], {
                    ...opts, autocomplete: 'off', onInput: value => { d[key] = value; d.dirty = true; }
                });
                mark(control.input, key);
                return control;
            };
            if (editable) {
                body.append(input('标题', 'title', { required: true, type: 'textarea', rows: 2 }));
                timeFields = el('div', 'cal-dates');
                timeInputs();
                body.append(mark(toggle('全天', d.times.allDay, value => setTime('allDay', value)), 'allDay'), timeFields,
                    input('地点', 'location'), input('备注', 'description', { type: 'textarea', rows: 3 }));
            } else {
                body.append(row(d.title || '无标题', durationText(d.times)));
                if (d.location) body.append(row('地点', d.location));
                if (d.description) body.append(row('备注', d.description));
            }
            if (d.existing && writable) {
                body.append(mark(btn('删除日程', () => commit('delete'), 'trash', 'danger'), 'delete'));
            }
            if (!writable || d.fallback) {
                const label = !d.existing ? '在系统日历中新建' : d.reason ? '在系统日历中查看' : '在系统日历中编辑';
                body.append(mark(btn(label, () => commit('system'), 'calendar'), 'system'));
            }
            root.replaceChildren(body);
        }

        function commit(action) {
            return exclusive(async () => {
                const d = draft;
                const deleting = action === 'delete';
                const external = action === 'system';
                const target = d.access.calendars.find(c => c.id === d.calendarId);
                const payload = { token: d.token, calendarId: d.calendarId, revision: d.times.revision };
                if (!deleting && !(external && d.existing)) {
                    if (!d.title.trim()) return toast('请填写日程标题');
                    if (!d.times.valid) return toast('结束时间须晚于开始时间');
                    Object.assign(payload, { title: d.title, location: d.location, description: d.description });
                }
                if (external && d.existing) {
                    if (d.dirty && !await confirm('打开原日程？', '本页未保存的修改不会带入系统日历。', '打开')) return;
                } else {
                    const title = deleting ? '删除日程？' : external ? '转到系统日历？' : d.existing ? '保存修改？' : '新建日程？';
                    const destination = external ? '系统日历' : target?.label;
                    const text = deleting ? `从“${destination}”删除“${d.originalTitle || '无标题'}”。同步设备上的日程也可能被删除。`
                        : `${d.title}\n${durationText(d.times)}\n${destination}`;
                    if (!await confirm(title, text, deleting ? '删除' : external ? '打开' : '保存', deleting)) return;
                    payload.confirmed = true;
                }
                if (!alive() || d !== draft || !root.isCurrent()) return;
                let result;
                try {
                    result = await call('calendar.' + action, payload);
                } catch (e) {
                    if (alive() && !external) {
                        d.fallback = true;
                        renderEditor();
                        resumePending = true;
                    }
                    throw e;
                }
                if (!alive()) return;
                if (external) {
                    systemOpened = true;
                    return;
                }
                draft = null;
                fromRecord = false;
                toast(deleting ? '日程已删除' : '日程已保存');
                await showDay(result.day || day);
            });
        }

        if (fromRecord) {
            B.busy(root);
            await open(null, params);
            if (!editing && alive()) await showDay(day);
        } else await showDay(day);
    });
})();
