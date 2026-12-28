/* Bind the Mean lab controls to the Android journal. No HTML from the bridge is interpreted. */
(() => {
  'use strict';
  const book = document.querySelector('#book'), host = window.JournalHost;
  const B = window.B = { native: !!host, errors: [], state: null };
  const requests = new Map(), routes = new Map(), stack = [];
  let serial = 0, revision = 0, guardDepth = 0, pendingRefresh, lastState, toastTimer;
  const top = () => stack.at(-1);
  const pad = n => String(n).padStart(2, '0');
  function day(d = new Date()) { return `${d.getFullYear()}-${pad(d.getMonth()+1)}-${pad(d.getDate())}`; }
  function time(ms) { const d = new Date(ms); return `${pad(d.getHours())}:${pad(d.getMinutes())}`; }
  const el = (tag, cls, ...children) => {
    const node = document.createElement(tag);
    if (cls) node.className = cls;
    node.append(...children.flat(Infinity).filter(v => v != null && v !== false));
    return node;
  };
  function icon(name, size = 20) {
    const template = document.createElement('template');
    template.innerHTML = Lab.icon(name, Number(size));
    return template.content.firstElementChild;
  }
  const animate = (node, frames, duration=330, easing='cubic-bezier(.22,.74,.23,1)', delay=0) => {
    if (!node || !node.isConnected || MeanControlEngine.quiet()) return;
    return node.animate(frames,{duration:duration/LabStyle.state.speed, delay, easing, fill:'backwards'});
  };
  function call(method, args={}) {
    return new Promise((resolve,reject) => {
      if (!host) return reject(Error('请在 Android 应用中打开'));
      const id = ++serial, raw = JSON.stringify({id,method,args});
      if(raw.length > 2450000) return reject(Error('内容过长，请分段保存'));
      const timer = setTimeout(() => {
        requests.delete(id); reject(Error('系统尚未响应，请核对保存状态'));
      }, ['permission','pick','capture'].includes(method) ? 600000 : 120000);
      requests.set(id,{resolve,reject,timer,parts:[]});
      try { host.postMessage(raw); }
      catch { requests.delete(id); clearTimeout(timer); reject(Error('连接中断，请重新打开应用')); }
    });
  }
  if(host) host.onmessage = ({data}) => {
    let m = JSON.parse(data);
    const pending = requests.get(m.id);
    if (!pending) return;
    if (m.part != null) {
      pending.parts.push(m.part);
      if (!m.last) return;
      m = JSON.parse(pending.parts.join(''));
    }
    requests.delete(m.id); clearTimeout(pending.timer);
    if(m.error) pending.reject(Error(m.error)); else pending.resolve(m.value);
  };
  function error(e) {
    if (e?.name === 'AbortError') return;
    const bug = ['TypeError','RangeError','ReferenceError','SyntaxError','InvalidStateError','NotFoundError'].includes(e?.name);
    if (bug) { B.errors.push(e.name); console.error('UI',e.name); }
    toast(bug ? '页面操作未完成，请重试' : e?.message || '操作未完成');
  }
  async function run(fn) { try { return await fn(); } catch(e) { error(e); } }
  window.addEventListener('error', e => { if(e.error) { B.errors.push('script'); error(e.error); } });
  window.addEventListener('unhandledrejection', e => { B.errors.push('promise'); error(e.reason); });
  function toast(text, label, fn) {
    const old = document.getElementById('labToast');
    clearTimeout(toastTimer);
    // Lab 020 owns its own timer. A separate node keeps undo actions alive for their full lifetime.
    if (!fn) {
      if (old?.classList.contains('ml-undo')) old.remove();
      Lab.toast(String(text));
      return;
    }
    if(old) old.remove();
    const undo = btn(label, () => { box.remove(); return fn(); }, '', 'bare');
    const box=el('div','ml-undo lab-float',el('span','',text),undo,el('i'));
    box.id='labToast'; box.setAttribute('role','status'); document.body.append(box);
    animate(box,[{opacity:0,translate:'-50% 16px'},{opacity:1,translate:'-50% 0'}],250);
    animate(box.lastElementChild,[{scale:'1 1'},{scale:'0 1'}],4500,'linear');
    toastTimer=setTimeout(()=>box.remove(),4500);
  }
  function guard(on) {
    guardDepth = Math.max(0,guardDepth+(on?1:-1));
    return run(()=>call('guard',{value:guardDepth>0}));
  }
  function haptic() { if (host && !MeanControlEngine.quiet()) call('haptic').catch(()=>{}); }
  function press(node, fn) {
    node.dataset.meanPress='jelly';
    let busy=false;
    node.addEventListener('click',async e=>{
      if (busy || node.disabled || node.closest('[inert]')) return;
      busy=true;
      try { await fn(e); } catch(e) { error(e); } finally { busy=false; }
    });
    return node;
  }
  function btn(label, fn, glyph='', kind='soft') {
    const cls = {primary:'solid',soft:'gel',danger:'danger',icon:'ico-btn',bare:'bare'}[kind] || 'gel';
    const n=el('button',`action ${cls}`,glyph ? icon(glyph,kind==='icon'?22:18) : null,kind!=='icon'?label:null);
    n.type='button'; n.setAttribute('aria-label',label);
    return press(n,fn);
  }
  function field(label,value='',o={}) {
    const input = el(o.type==='textarea'?'textarea':'input');
    if(input.localName==='input') input.type=o.type || 'text'; else input.rows=o.rows||3;
    input.value = value ?? '';
    for(const key of ['required','min','max','maxLength','autocomplete','readOnly','placeholder','disabled','step']) if(o[key]!==undefined) input[key]=o[key];
    input.setAttribute('aria-label',label);
    if(o.onInput) input.addEventListener('input',()=>run(()=>o.onInput(input.value)));
    const node=el('label','mi mi-slip field',label ? el('span','caption',label) : null,input);
    return Object.assign(node,{input});
  }
  function select(label,value,options,change) {
    const input=el('select'); input.setAttribute('aria-label',label);
    for (const [key,name] of options) { const option=el('option','',name); option.value=key; input.append(option); }
    input.value=value ?? '';
    if(change) input.onchange=()=>run(()=>change(input.value));
    return Object.assign(el('label','mi mi-slip field picker',el('span','caption',label),input),{input});
  }
  function group(title,...rows) { return el('section','group',title?el('h2','',title):null,rows); }
  const hint = text => el('p','hint',text);
  function row(title,summary='',end=null,action=null) {
    const content=el('span','row-label',el('span','row-name',title),summary?el('span','hint',summary):null);
    const n = el(action?'button':'div','row',content,end);
    if(action){n.type='button';press(n,action);}
    return n;
  }
  function toggle(label,value,change,detail='') {
    const host=el('span','toggle');
    const control=MeanControls.mount(host,'003',{label,value,onCommit:v=>run(async()=>{
      haptic();
      try { await change(v); } catch(e) { control.update({value:!v}); throw e; }
    })});
    const n=row(label,detail,host);
    n.querySelector('.row-label').onclick=()=>control.element.click();
    return Object.assign(n,{input:control.element,control});
  }
  function segment(label,options,index,change) {
    const strip=el('div','mc-strip gel',el('i','mc-slug'),options.map(text=>el('button','',text)));
    strip.setAttribute('aria-label',label);
    const holder=el('div','demo adapter segments',strip);
    if(options.length>4) holder.classList.add('scroll-strip');
    const control=MeanDeskControls.segment(strip,{value:Math.max(index,0),onCommit:(v,old)=>{
      haptic();
      if(options.length>4) strip.querySelector('.mc-lit')?.scrollIntoView({block:'nearest',inline:'nearest'});
      run(async()=>{try {await change(v);} catch(e) {control.update(old);throw e;}});
    }});
    return Object.assign(holder,{control});
  }
  function search(label,value,change) {
    const node=el('div');
    const control=MeanControls.mount(node,'025',{label,placeholder:label,value,onCommit:v=>run(()=>change(v))});
    return Object.assign(node,{input:control.input,control});
  }
  const actions=(...buttons)=>el('div','actions',buttons);
  const pair=(...buttons)=>el('div','demo adapter',el('div','lab-pair',buttons));
  function busy(node) {
    const box=el('div','loading'); box.setAttribute('role','status');box.setAttribute('aria-label','正在读取');
    node.replaceChildren(box);Lab.mount(box,65);
    const item=box.querySelector('button');item.click();item.inert=true;
    const watch=new MutationObserver(()=>{if(!box.isConnected){watch.disconnect();Lab.dispose(box);}});
    watch.observe(book,{childList:true,subtree:true});
    setTimeout(()=>{watch.disconnect(); Lab.dispose(box);},4000);
  }
  function dialog(title, content, {sheet=false,onCancel}={}) {
    const d=el('dialog',sheet?'ml-sheet bottom-sheet':'lab-float ml-question');
    d.setAttribute('aria-label',title);
    const body=el('div','dialog-body',title?el('h2','',title):null,content);
    if(sheet){
      const handle=el('button','ml-handle',el('i'));handle.setAttribute('aria-label','收起');handle.onclick=()=>d.close();
      d.append(handle);
      let shift=0;
      MeanSheetDrag(handle,'clientY',{
        start(){shift=0;d.classList.add('ml-loose');},
        move(y){shift=y<0?12*Math.tanh(y/34):y;d.style.transform=`translateY(${shift}px)`;},
        end(y,v,cancel){d.classList.remove('ml-loose');if(!cancel&&(y+v*65>Math.min(120,d.offsetHeight*.33)))d.close();else d.style.transform='';}
      });
    }
    d.append(body);document.body.append(d);
    d.addEventListener('click',e=>{if(e.target===d){const r=d.getBoundingClientRect();if(e.clientY<r.top||e.clientY>r.bottom||e.clientX<r.left||e.clientX>r.right)d.close();}});
    d.onclose=()=>{d.remove();onCancel?.();};d.showModal();
    animate(d,[{opacity:.12,transform:sheet?'translateY(72%)':'translateY(15px) scale(.92)'},{opacity:1,transform:'none'}],sheet?380:275,'cubic-bezier(.2,.86,.27,1.06)');
    return d;
  }
  const confirm=(title,description,ok='确定',danger=false)=>new Promise(resolve=>{
    const exit=value=>{resolve(value);d.close();};
    const d=dialog(title,[hint(description),pair(btn('取消',()=>exit(false)),btn(ok,()=>exit(true),'',danger?'danger':'primary'))],{onCancel:()=>resolve(false)});
  });
  function page(name,title,render){routes.set(name,{title,render});}
  function activate(n,active) {
    n.frame.inert=!active;n.frame.classList.toggle('active',active);
    n.frame.setAttribute('aria-hidden',String(!active));
  }
  function go(name,params={}) {
    const route=routes.get(name), parent=top();
    if(!route) throw Error('页面尚未载入，请重新打开应用');
    if(stack.length>18) return toast('请先返回之前的页面');
    if(parent){parent.focus=document.activeElement;document.activeElement?.blur();activate(parent,false);}
    const root=el('div','page-body'),title=el('h1','',route.title),tools=el('div','tools');
    const backBtn=btn('返回',handleBack,'back','icon');backBtn.classList.add('back');
    const head=el('header','page-header',backBtn,title,tools);
    const frame=el('section','page',name==='home'?null:head,root);
    frame.dataset.page=name;
    const controller=new AbortController(),entry={frame,root,controller};
    Object.assign(root,{signal:controller.signal,actions:(...els)=>tools.replaceChildren(...els.filter(Boolean)),setTitle:t=>title.textContent=t,isCurrent:()=>top()===entry});
    stack.push(entry);activate(entry,true);book.append(frame);
    if(parent){
      animate(frame,[{transform:'translateX(52px) scale(.975)',opacity:0},{transform:'none',opacity:1}],355);
      animate(parent.frame,[{transform:'none'},{transform:'translateX(-17px) scale(.974)'}],330);
    }
    return run(async()=>{try{await route.render(root,params);}catch(e){
      if(!root.signal.aborted){root.replaceChildren(hint('页面未能载入'),btn('重试',()=>route.render(root,params),'refresh'));throw e;}
    }});
  }
  function back(resume=true) {
    if(stack.length<2)return false;
    const prev=stack.pop(),next=top();
    activate(prev,false);prev.controller.abort();activate(next,true);
    const leave=animate(prev.frame,[{transform:'none',opacity:1},{transform:'translateX(66px) scale(.962)',opacity:0}],245);
    if(leave)leave.finished.then(()=>prev.frame.remove(),()=>prev.frame.remove());else prev.frame.remove();
    if(resume){
      animate(next.frame,[{transform:'translateX(-14px) scale(.986)'},{transform:'none'}],270);
      if(next.focus?.isConnected && next.focus.matches('button:focus-visible')) next.focus.focus({preventScroll:true});
      run(()=>next.root.onResume?.());
    }
    return true;
  }
  function home() { while(stack.length>1)back(stack.length===2); }
  function handleBack(){
    const active=document.querySelector('dialog[open]');if(active){active.close();return true;}
    if(top()?.root.onBack?.())return true;
    return back();
  }
  async function refresh(force=false) {
    const version=++revision, data=await call('refresh',{force});
    if(version<refresh.accepted)return;
    refresh.accepted=version;
    const line=JSON.stringify(data);
    if(line===lastState)return;
    lastState=line; B.state=data;
    if(top()) await top().root.onUpdate?.();
  }
  function event(type){
    if(!B.state || !top())return;
    if(type==='storageError')return toast('本机记录读取失败','重试',()=>refresh(true));
    if(type==='resume'){run(()=>top()?.root.onResume?.());B.appearance?.();}
    if(type==='share'||type==='resume')run(()=>B.incoming?.());
    if(type==='changed') {clearTimeout(pendingRefresh);pendingRefresh=setTimeout(()=>run(refresh),85);}
  }
  async function open(){
    busy(book);
    try {
      await call('ready');B.appearance();await refresh();book.replaceChildren();await go('home');
    } catch(e){book.replaceChildren(group('日笺',hint(e.message),btn('重新读取',open,'refresh')));}
  }
  Object.assign(B,{el,btn,field,select,group,row,toggle,segment,search,call,guard,icon,go,back,home,page,time,day,run,dialog,confirm,toast,haptic,handleBack,animate,press,pair,hint,actions,busy,refresh,event,open});
})();
