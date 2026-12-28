(function () {
    'use strict';

    const B = window.B;
    const { btn, call, toggle, group, row, toast } = B;

    B.page('alerts', '通知与提醒', async root => {
        let denied = false;
        let shown;
        let links;
        let queue = Promise.resolve();
        let revision = 0;

        const system = (kind, channel) => () => call('system', channel ? { kind, channel } : { kind });
        const settings = system('alerts');

        // Mean switches commit a new value immediately. Keep the mounted controls (and their
        // spring animation) unless a failed write or a change outside this page needs a reset.
        function option(id, key, title, detail = '') {
            const control = toggle(title, shown[key], value => {
                if (root.signal.aborted || !shown) return;
                shown[key] = value;
                return update(async () => {
                    const state = await call('alerts.set', { [key]: value });
                    if (key !== 'onLockScreen' && value && shown[key] && !state.permission &&
                        !denied && !root.signal.aborted && root.isCurrent()) {
                        return requestPermission();
                    }
                    return state;
                });
            }, detail);
            control.id = id;
            return control;
        }

        async function requestPermission() {
            if (denied || root.signal.aborted || !root.isCurrent()) return call('alerts.status');
            denied = !await call('permission', { kind: 'alerts' });
            return call('alerts.refresh');
        }

        function render(state) {
            if (state.permission) denied = false;
            if (!shown || ['ongoing', 'reminders', 'onLockScreen'].some(key => state[key] !== shown[key])) {
                shown = { ...state };
                const controls = group('',
                    option('alerts-ongoing', 'ongoing', '通知栏显示今日待办', '可直接速记或完成首项'),
                    option('alerts-reminders', 'reminders', '到时提醒'),
                    option('alerts-lock', 'onLockScreen', '在锁屏上显示事项内容', '快捷操作仍需解锁')
                );
                links = group('');
                root.replaceChildren(controls, links);
            }
            const rows = [];
            if (!state.enabled) {
                const ask = !state.permission && !denied;
                rows.push(row('系统通知已关闭', '待办和提醒暂时无法送达',
                    ask ? btn('允许通知', () => update(requestPermission), 'check', 'primary')
                        : btn('打开系统通知设置', settings, 'settings', 'icon')));
            } else {
                if (state.ongoing && state.todayBlocked) {
                    rows.push(row('今日待办通知已关闭', '',
                        btn('开启今日待办通知', system('alerts', 'today'), 'settings', 'icon')));
                }
                if (state.reminders && state.dueBlocked) {
                    rows.push(row('到时提醒通知已关闭', '',
                        btn('开启到时提醒通知', system('alerts', 'due'), 'settings', 'icon')));
                } else if (state.reminders && !state.exact) {
                    rows.push(row('允许精确提醒', '未授权时仍会提醒，时间可能延后',
                        btn('允许精确提醒', system('exact'), 'clock', 'icon')));
                }
            }
            links.replaceChildren(...rows);
            links.hidden = rows.length === 0;
            if (state.enabled) root.actions(btn('系统通知设置', settings, 'settings', 'icon'));
            else root.actions();
        }

        // Serialize fast toggles and Android's resume callback. Only the latest result paints.
        function update(operation) {
            const ticket = ++revision;
            queue = queue.then(async () => {
                let state;
                try {
                    state = await operation();
                } catch (error) {
                    if (root.signal.aborted) return;
                    toast(error.message || '通知设置未更新');
                    try {
                        state = await call('alerts.status');
                    } catch (_) {
                        if (root.signal.aborted || ticket !== revision) return;
                        shown = null;
                        root.replaceChildren(group('', row('无法读取通知设置', '',
                            btn('重试', reload, 'refresh', 'icon'))));
                        return;
                    }
                }
                if (!root.signal.aborted && ticket === revision) render(state);
            });
            return queue;
        }

        function reload() {
            if (root.signal.aborted) return;
            return update(() => call('alerts.refresh'));
        }

        root.onResume = reload;
        B.busy(root);
        await update(() => call('alerts.status'));
    });
})();
