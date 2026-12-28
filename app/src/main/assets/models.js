(function () {
  'use strict';

  const B = window.B;
  const { el, btn, field, group, row, call, toast } = B;
  const providers = [
    ['https://api.deepseek.com/v1', 'DeepSeek'],
    ['https://api.openai.com/v1', 'OpenAI'],
    ['https://dashscope.aliyuncs.com/compatible-mode/v1', '通义千问'],
    ['', '其他兼容服务']
  ];
  let sequence = 0;
  const requestId = () => 'model-' + Date.now() + '-' + (++sequence);
  const preset = address => providers.some(([base]) => base === address) ? address : '';

  function protect(root) {
    B.guard(true);
    root.signal.addEventListener('abort', () => {
      root.replaceChildren();
      B.guard(false);
    }, { once: true });
  }

  function cancel(request) {
    if (request) B.run(() => call('model.cancel', { request }));
  }

  B.page('models', '模型服务', async root => {
    protect(root);
    async function load() {
      B.busy(root);
      try {
        const status = await call('model.status');
        if (!root.signal.aborted) settings(root, status);
      } catch (error) {
        if (root.signal.aborted) return;
        root.replaceChildren(group('', B.hint(error.message), btn('重试', load, 'refresh')));
      }
    }
    await load();
  });

  function settings(root, initial) {
    let saved = initial;
    let request = '';
    let working = false;
    const initialAddress = saved.address || providers[0][0];
    const provider = B.select('服务商', preset(initialAddress), providers, changeProvider);
    const address = field('API 基础地址', initialAddress, {
      type: 'url', placeholder: 'https://example.com/v1', readOnly: !!preset(initialAddress),
      autocomplete: 'off', required: true, onInput: changeAddress
    });
    const key = field('API 密钥', '', {
      type: 'password', autocomplete: 'off', maxLength: 8192,
      onInput: () => { choices.replaceChildren(); notice.replaceChildren(); }
    });
    const model = field('模型 ID', saved.model, {
      required: true, maxLength: 256, autocomplete: 'off', onInput: () => notice.replaceChildren()
    });
    provider.input.id = 'model-provider';
    address.input.id = 'model-address';
    key.input.id = 'model-key';
    model.input.id = 'model-id';
    key.input.spellcheck = model.input.spellcheck = address.input.spellcheck = false;
    const status = el('div');
    const choices = el('div');
    const notice = el('div');
    notice.setAttribute('aria-live', 'polite');
    const existing = el('div');
    const list = btn('加载模型', () => perform('list'), 'download');
    const test = btn('测试连接', () => perform('test'), 'link');
    const save = btn('保存并启用', () => perform('save'), 'check', 'primary');
    list.id = 'model-list';
    test.id = 'model-test';
    save.id = 'model-save';
    const stop = btn('取消请求', () => cancel(request), 'close', 'bare');
    const fields = [provider.input, address.input, key.input, model.input];

    function sameAddress() {
      return saved.configured && address.input.value.trim().replace(/\/+$/, '') === saved.address;
    }

    function changeAddress() {
      key.input.value = '';
      key.input.placeholder = sameAddress() ? '留空沿用本机密钥' : '';
      choices.replaceChildren();
      notice.replaceChildren();
    }

    function changeProvider(value) {
      const useSaved = saved.configured && value === preset(saved.address);
      address.input.readOnly = !!value;
      address.input.value = useSaved ? saved.address : value;
      model.input.value = useSaved ? saved.model : '';
      changeAddress();
    }

    function showSaved() {
      status.replaceChildren();
      existing.replaceChildren();
      if (!saved.configured) return;
      status.append(row(saved.enabled ? '正在使用' : '已停用', saved.model + ' · ' + saved.address));
      const remove = btn('删除设置和密钥', () => perform('delete'), 'trash', 'danger');
      remove.id = 'model-delete';
      if (saved.enabled) {
        const disable = btn('停用', () => perform('disable'), 'minus');
        disable.id = 'model-disable';
        existing.append(B.actions(disable, remove));
      } else {
        existing.append(B.actions(remove));
      }
    }

    function pickModel(ids) {
      const results = el('div');
      const select = id => {
        model.input.value = id;
        choices.replaceChildren();
        notice.replaceChildren();
      };
      function filter(query) {
        const needle = query.trim().toLowerCase();
        const matches = ids.filter(id => id.toLowerCase().includes(needle));
        results.replaceChildren();
        if (!matches.length) results.append(B.hint('没有匹配的模型'));
        let shown = 0;
        function more() {
          const page = matches.slice(shown, shown + 20);
          page.forEach(id => results.append(row(id, '', null, () => select(id))));
          shown += page.length;
          if (shown < matches.length) {
            const next = btn('更多模型', () => { next.remove(); more(); }, 'plus', 'bare');
            results.append(next);
          }
        }
        more();
      }
      choices.replaceChildren(btn('收起列表', () => choices.replaceChildren(), 'close', 'bare'));
      if (ids.length > 8) choices.append(B.search('搜索模型', '', filter));
      choices.append(results);
      filter('');
    }

    async function perform(action) {
      if (working || root.signal.aborted) return;
      const usesConfig = action === 'list' || action === 'test' || action === 'save';
      if (usesConfig) {
        const base = address.input.value.trim();
        if (!/^https:\/\/[^/\s?#]+/i.test(base)) {
          address.input.focus();
          return toast('请填写 HTTPS 服务地址');
        }
        if (!sameAddress() && !key.input.value.trim()) {
          key.input.focus();
          return toast('请填写该服务的 API 密钥');
        }
        if (action !== 'list' && !model.input.value.trim()) {
          model.input.focus();
          return toast('请填写或加载模型 ID');
        }
      }
      if (action === 'delete' && !await B.confirm('删除模型设置和密钥？',
        '本机密钥将一并移除，已保存的回答会保留。', '删除', true)) return;
      if (action === 'save' && saved.configured && !sameAddress() &&
          !await B.confirm('替换模型服务？', '原服务的密钥会从本机移除。', '替换并启用')) return;
      if (working || root.signal.aborted) return;
      working = true;
      request = action === 'list' || action === 'test' ? requestId() : '';
      choices.replaceChildren();
      fields.concat([list, test, save]).forEach(input => { input.disabled = true; });
      existing.replaceChildren();
      const progress = el('div');
      notice.replaceChildren(progress);
      if (request) notice.append(stop);
      B.busy(progress);
      try {
        const result = await call('model.' + action, usesConfig ? {
          request, address: address.input.value.trim(), model: model.input.value.trim(), key: key.input.value
        } : {});
        if (root.signal.aborted) return;
        notice.replaceChildren();
        if (action === 'list') {
          if (!Array.isArray(result) || !result.length) throw new Error('没有可用模型，请手动填写模型 ID');
          pickModel(result);
        } else if (action === 'test') {
          if (result !== true) throw new Error('没有收到模型的测试回复');
          notice.append(B.hint('已收到模型的测试回复'));
        } else {
          saved = result;
          provider.input.value = preset(saved.address || providers[0][0]);
          changeProvider(provider.input.value);
          toast(action === 'delete' ? '已删除' : action === 'disable' ? '已停用' : '已保存并启用');
        }
      } catch (error) {
        if (!request && !root.signal.aborted) {
          // A storage failure may have removed the configuration or disabled the service.
          try {
            saved = await call('model.status');
            key.input.placeholder = sameAddress() ? '留空沿用本机密钥' : '';
          } catch (_) {
            if (!root.signal.aborted) toast('请重新打开模型设置核对状态');
          }
        }
        if (!root.signal.aborted) notice.replaceChildren(B.hint(error.message));
      } finally {
        request = '';
        working = false;
        fields.concat([list, test, save]).forEach(input => { input.disabled = false; });
        if (!root.signal.aborted) showSaved();
      }
    }

    root.signal.addEventListener('abort', () => {
      key.input.value = '';
      cancel(request);
    }, { once: true });
    changeAddress();
    showSaved();
    root.replaceChildren(status, group('', provider, address, key, model,
      B.pair(list, test), notice, choices,
      B.hint('密钥在本机加密保存。加载和测试会使用上方地址及密钥，测试会发送问候，可能计费。')),
      group('', B.hint('启用后，速记只发送未识别的短词，每词一至两个汉字。提问前会单独确认。请避开敏感信息。'),
        save, existing));
  }

  B.suggest = async tokens => {
    if (!Array.isArray(tokens)) return {};
    const words = [...new Set(tokens.filter(t => typeof t === 'string' && /^[\u3400-\u4dbf\u4e00-\u9fff]{1,2}$/.test(t)))].slice(0, 32);
    if (!words.length) return {};
    const response = await call('model.suggest', { tokens: words });
    const result = {};
    for (const word of words) {
      if (response && typeof response[word] === 'string' && response[word].trim()) result[word] = response[word];
    }
    return result;
  };

  // Store the question only for the lifetime of this operation, outside navigation parameters.
  const questions = new Map();
  B.ask = async entry => {
    if (!entry || entry.hidden || entry.sensitive || entry.topic === 'PRIVATE' || !entry.text || !entry.text.trim()) {
      toast('只能向模型发送非私密的记录正文');
      return;
    }
    const status = await call('model.status');
    if (!status.enabled) {
      if (await B.confirm('模型服务未启用', '请先选择服务并保存密钥。', '模型设置')) B.go('models');
      return;
    }
    const id = entry.id;
    const text = entry.text;
    const { address, model } = status;
    if (!await B.confirm('将这条记录发给模型？',
      model + ' · ' + address + '\n只发送正文，不含附件或历史。回答会保存为后续记录，可能计费。', '发送')) return;
    const request = requestId();
    try {
      await new Promise((resolve, reject) => {
        questions.set(request, { resolve, args: { request, id, text, address, model, confirmed: true } });
        Promise.resolve(B.go('modelAsk', { request })).catch(reject);
      });
    } finally {
      questions.delete(request);
    }
  };

  B.page('modelAsk', '询问模型', async (root, { request }) => {
    const pending = questions.get(request);
    if (!pending) return B.back();
    questions.delete(request);
    let active = true;
    const stop = btn('取消请求', () => cancel(request), 'close');
    const progress = el('div');
    root.signal.addEventListener('abort', () => {
      if (active) cancel(request);
      pending.resolve();
    }, { once: true });
    root.replaceChildren(group('', B.hint(pending.args.model), progress, stop));
    B.busy(progress);
    try {
      const saved = await call('model.ask', pending.args);
      if (saved !== true) throw new Error('回答没有保存');
      active = false;
      try {
        await B.refresh();
        toast('回答已保存为后续记录');
      } catch (_) {
        toast('回答已保存，请重新打开记录查看');
      }
    } catch (error) {
      active = false;
      if (!root.signal.aborted) toast(error.message);
    } finally {
      if (!root.signal.aborted && root.isCurrent()) B.back();
      pending.resolve();
    }
  });
})();
