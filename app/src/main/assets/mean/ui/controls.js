/* Source specimens: 003/004 and 006 from core, 025/026 from inputs. Classic script; no dependencies. */
(() => {
  'use strict';
  const {installGesture,quiet,clamp}=window.MeanControlEngine;
  let serial=0;const mounted=new WeakMap(),meta=(source,event,phase='commit')=>({source,event,phase});
  const put=(tag,cls)=>{const n=document.createElement(tag);if(cls)n.className=cls;return n};
  const FOCUS={preventScroll:true};
  const SEARCH='<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.65" stroke-linecap="round" aria-hidden="true"><circle cx="10.8" cy="10.8" r="6.4"/><path d="m15.4 15.4 4 4"/></svg>';
  const CLOSE='<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" aria-hidden="true"><path d="m8 8 8 8m0-8-8 8"/></svg>';
  function svgGlyph(){
    const n=++serial,a='mu-base-'+n,b='mu-active-'+n,c='mu-shine-'+n,clip='mu-clip-'+n;
    return '<svg class="tc-glyph" viewBox="0 0 28 28" aria-hidden="true" focusable="false"><defs>'+
      '<linearGradient id="'+a+'" x1="0" y1="0" x2=".9" y2="1"><stop class="tc-peach-hi"/><stop class="tc-peach-lo" offset="1"/></linearGradient>'+
      '<linearGradient id="'+b+'" x1="0" y1="0" x2="1" y2="1"><stop class="tc-mint-hi"/><stop class="tc-mint-lo" offset=".52"/><stop class="tc-peach-hi" offset="1"/></linearGradient>'+
      '<clipPath id="'+clip+'"><rect x="3" y="3" width="22" height="22" rx="7"/></clipPath>'+
      '<linearGradient id="'+c+'" x1="0" y1="0" x2="0" y2="1"><stop stop-color="#fff" stop-opacity=".60"/><stop offset="1" stop-color="#fff" stop-opacity=".07"/></linearGradient>'+
      '</defs><rect class="tc-cell-base" x="2.6" y="2.6" width="22.8" height="22.8" rx="7.3" style="fill:url(#'+a+')"/>'+
      '<g class="tc-cell-active" clip-path="url(#'+clip+')"><rect class="tc-cell-drift" x="-4" y="-2" width="39" height="31" style="fill:url(#'+b+')"/></g>'+
      '<rect class="tc-cell-edge" x="3.6" y="3.6" width="20.8" height="20.8" rx="6.4" style="fill:none;stroke:url(#'+c+')"/>'+
      '<path class="tc-path" pathLength="1" d="m8.1 14 3.7 3.8 8.1-8.2"/></svg>';
  }
  function lifecycle(element,external,cleanup){
    const own=new AbortController(),signal=own.signal;
    const on=(node,type,fn,extra)=>node.addEventListener(type,fn,{...extra,signal});
    function destroy(){
      if(signal.aborted)return;
      external?.removeEventListener('abort',destroy);own.abort();cleanup?.();
      mounted.delete(element);
    }
    if(external?.aborted)queueMicrotask(destroy);else external?.addEventListener('abort',destroy,{once:true});
    return {signal,on,destroy};
  }
  const nodeFrom=(host,input,selector)=>input||host.matches?.(selector)&&host||host.querySelector?.(selector);
  function configure(node,o){
    if(o.label!==undefined&&o.label!==null)node.setAttribute('aria-label',o.label);
    if(o.disabled!==undefined)node.disabled=!!o.disabled;
  }
  function buttonControl(host,kind,opts){
    const existing=nodeFrom(host,opts.element,'button'),node=existing||put('button'),sw=kind==='switch';
    if(mounted.has(node)){const prior=mounted.get(node);prior.destroy()}
    const opt={...opts};let value=opt.value??(node.getAttribute('aria-checked')==='true'||node.getAttribute('aria-pressed')==='true');
    const variant=opts.variant||node.dataset.tactile||(sw?'switch':'check');
    node.type='button';node.dataset.tactile=variant;node.dataset.meanControl=kind;
    node.classList.add('mu-toggle');node.setAttribute('role',kind);
    const mirror=node.hasAttribute('aria-pressed');
    if(!existing){host.append(node);if(opts.text||opts.variant==='row'){const t=put('span','mu-caption');t.textContent=opts.text||opts.label||'';node.append(t)}}
    let glyph=node.querySelector('.tc-glyph'),track=sw&&(node.classList.contains('tc-track')?node:node.querySelector('.tc-track')),knob;
    const appended=[];
    if(sw){
      if(!track){track=put('i','tc-track');track.setAttribute('aria-hidden','true');node.append(track);appended.push(track)}
      knob=track.querySelector('.tc-knob');
      if(!knob){knob=put('i','tc-knob');knob.setAttribute('aria-hidden','true');track.append(knob);appended.push(knob)}
      if(!track.querySelector('.tc-gleam')){
        const gleam=put('i','tc-gleam');gleam.setAttribute('aria-hidden','true');track.prepend(gleam);appended.push(gleam);
      }
    }else if(!glyph){
      node.insertAdjacentHTML('afterbegin',svgGlyph());glyph=node.querySelector('.tc-glyph');appended.push(glyph);
    }
    const life=lifecycle(node,opts.signal,()=>{
      node.classList.remove('mu-dragging');node.style.removeProperty('--tc-progress');
      if(!existing)node.remove();else appended.forEach(n=>n?.remove())
    });
    function sync(){node.setAttribute('aria-checked',!!value);if(mirror)node.setAttribute('aria-pressed',!!value);configure(node,opt)}
    function commit(next,m){
      if(node.disabled||value===next)return;
      value=!!next;sync();opt.onCommit?.(value,m);
    }
    const draggable=sw&&opts.draggable!==false;
    life.on(node,'click',e=>{if(!draggable||e.detail===0)commit(!value,meta(e.detail===0?'keyboard':'click',e))});
    if(sw)life.on(node,'keydown',e=>{
      if(e.isComposing||!['ArrowLeft','ArrowRight'].includes(e.key))return;
      e.preventDefault();const rtl=getComputedStyle(node).direction==='rtl';commit((e.key==='ArrowRight')!==rtl,meta('keyboard',e));
    });
    if(draggable){
      let x=0,trackRect,rtl;
      installGesture(node,{kind:'scrub',signal:life.signal,lens:knob||node,continuous:true,getValue:()=>value,tapToggles:x=>!x,
        valueAt(e,r){const box=trackRect||r,left=Math.min(20,box.width*.25);x=clamp((e.clientX-box.left-left)/Math.max(1,box.width-left*2),0,1);if(rtl)x=1-x;return value?x>.42:x>=.58},
        onStart(){trackRect=track.getBoundingClientRect();rtl=getComputedStyle(node).direction==='rtl';node.classList.add('mu-dragging')},
        onPreview(v,m){if(!quiet())node.style.setProperty('--tc-progress',x);opt.onPreview?.(v,m)},
        onCommit(v,m){node.classList.remove('mu-dragging');node.style.removeProperty('--tc-progress');commit(v,m)},
        onCancel(v,m){node.classList.remove('mu-dragging');node.style.removeProperty('--tc-progress');opt.onCancel?.(v,m)}
      });
    }
    const api={element:node,input:node,root:node,sync,focus:()=>node.focus(FOCUS),destroy:life.destroy,update(partial={}){
      Object.assign(opt,partial);if(partial.value!==undefined)value=!!partial.value;sync();
    }};
    sync();mounted.set(node,api);return api;
  }
  function rangeControl(host,opts){
    const existing=nodeFrom(host,opts.element,'input[type=range]'),input=existing||put('input');
    if(mounted.has(input))mounted.get(input).destroy();
    const opt={...opts};
    input.type='range';input.dataset.meanControl='range';
    const root=put('div','mean-curve');
    root.innerHTML='<svg viewBox="0 0 300 48" preserveAspectRatio="none" aria-hidden="true"><path/><path pathLength="300"/></svg><i class="mean-curve-thumb" aria-hidden="true"></i>';
    if(existing)input.before(root);else host.append(root);root.prepend(input);input.classList.add('mean-curve-input');
    const paths=root.querySelectorAll('path'),bubble=opt.valueBubble?put('span','mean-curve-value'):null;
    if(bubble){bubble.setAttribute('aria-hidden','true');root.append(bubble)}
    let moving=false,committed,synth=false;
    const life=lifecycle(input,opts.signal,()=>{
      if(existing){root.before(input);input.classList.remove('mean-curve-input')}
      root.remove();
    });
    function display(n,down=false){
      const min=Number(input.min||0),max=Number(input.max||100),p=(n-min)/(max-min||1),x=12+276*p,y=down&&!quiet()?12:23;
      const d='M0 30H'+Math.max(0,x-43)+' C'+Math.max(0,x-18)+' 30 '+Math.max(0,x-19)+' '+y+' '+x+' '+y+' S'+Math.min(300,x+18)+' 30 '+Math.min(300,x+43)+' 30 H300';
      paths.forEach(a=>a.setAttribute('d',d));paths[1].style.strokeDasharray=x+' 300';
      root.style.setProperty('--mean-curve-x',x/3+'%');root.style.setProperty('--mean-curve-y',y+'px');
      const shown=String(opt.format?opt.format(n):n);input.setAttribute('aria-valuetext',shown);if(bubble)bubble.textContent=shown;
      root.classList.toggle('mean-disabled',input.disabled);
    }
    function paint(n,held,m){
      display(n,held);
      opt.legacyPreview?.(n,held,m?.phase==='cancel');
      if(held)opt.onPreview?.(n,m);
    }
    function update(partial={}){
      const rules=['min','max','step','value'];
      Object.assign(opt,partial);
      for(const key of rules)if(partial[key]!==undefined)input[key]=String(partial[key]);
      configure(input,opt);committed=Number(input.value);if(!moving||input.disabled)paint(committed,false);
    }
    function handleCommit(next,m){
      if(input.disabled)return;
      input.value=String(next);next=Number(input.value);
      const changed=next!==committed;committed=next;paint(next,false);
      if(changed)opt.onCommit?.(next,m);
      if(changed&&opt.legacyNative&&m.source==='pointer'){
        synth=true;
        try{input.dispatchEvent(new Event('input',{bubbles:true}));input.dispatchEvent(new Event('change',{bubbles:true}))}finally{synth=false}
      }
    }
    function native(e){if(!synth)handleCommit(Number(input.value),meta('keyboard',e))}
    life.on(input,'input',native);life.on(input,'change',native);
    installGesture(root,{kind:'scrub',signal:life.signal,disabled:()=>input.disabled,focus:()=>input.focus(FOCUS),getValue:()=>Number(input.value),
      valueAt(e,r){
        const u=clamp((e.clientX-r.left-r.width*.04)/(r.width*.92||1),0,1),min=Number(input.min||0),max=Number(input.max||100),step=Number(input.step)||1;
        return input.step==='any'?min+(max-min)*u:clamp(Number((min+Math.round((max-min)*u/step)*step).toFixed(10)),min,max);
      },
      onPreview(n,m){moving=true;root.classList.add('mean-curve-dragging');paint(n,true,m)},
      onCommit(n,m){moving=false;root.classList.remove('mean-curve-dragging');handleCommit(n,m)},
      onCancel(n,m){moving=false;root.classList.remove('mean-curve-dragging');paint(Number(input.value),false,m);opt.onCancel?.(n,m)}
    });
    const api={element:input,input,root,focus:()=>input.focus(FOCUS),destroy:life.destroy,update,sync:()=>{
      committed=Number(input.value);if(!moving||input.disabled)paint(committed,false);
    }};
    update(opt);mounted.set(input,api);return api;
  }
  function searchControl(host,opts){
    const found=nodeFrom(host,opts.element,'input'),input=found||put('input');
    if(mounted.has(input))mounted.get(input).destroy();
    const root=host===input?input.parentElement:host, opt={...opts};
    if(!found){input.type='search';root.classList.add('mu-created-search');root.append(input)}
    input.dataset.meanControl='search';
    root.classList.add('mean-search-field');
    let marker=null;
    if(opt.decorativeIcon!==false&&!root.querySelector('.mean-search-mark')){marker=put('span','mean-search-mark');marker.innerHTML=SEARCH;root.prepend(marker)}
    const clear=put('button','mean-search-clear');clear.type='button';clear.setAttribute('aria-label','清空搜索');clear.innerHTML=CLOSE;input.after(clear);
    let suggestions=Array.isArray(opt.suggestions)?opt.suggestions:null,list=null,listCreated=false,selected=-1,previous=input.value,composing=false,justEnded=0,expanded=!!opt.expanded;
    if(suggestions){
      list=opt.listElement||put('div','mu-suggestions');if(!opt.listElement){root.after(list);listCreated=true}
      list.id||='mu-search-'+(++serial);list.setAttribute('role','listbox');
    }
    const life=lifecycle(input,opts.signal,()=>{clear.remove();marker?.remove();if(listCreated)list?.remove();if(!found)input.remove();root.classList.remove('mean-search-field','mu-created-search')});
    installGesture(root,{kind:'press',signal:life.signal});
    function sync(){clear.hidden=!input.value||input.inert||input.disabled}
    function notify(m){
      sync();if(composing||input.value===previous)return;
      previous=input.value;opt.onPreview?.(input.value,{...m,phase:'preview'});
      opt.onCommit?.(input.value,m);
      if(opt.onUpdate&&opt.onUpdate!==opt.onCommit)opt.onUpdate(input.value,m);
    }
    function putText(value,{notify:announce=true,source='program',event}={}){
      input.value=String(value??'');
      if(announce)notify(meta(source,event));else{previous=input.value;sync()}
    }
    function active(index){
      selected=index;
      if(!list)return;
      const rows=[...list.children];
      rows.forEach((r,i)=>{r.setAttribute('aria-selected',String(i===selected));if(i===selected)r.scrollIntoView?.({block:'nearest'})});
      if(rows[index])input.setAttribute('aria-activedescendant',rows[index].id);else input.removeAttribute('aria-activedescendant');
    }
    function choose(index,e){
      const item=suggestions?.[index];if(item===undefined)return;
      const value=typeof item==='string'?item:item.value??item.label??'';
      putText(value,{source:'suggestion',event:e});expanded=false;draw();input.focus(FOCUS);
      opt.onPick?.(item,meta('suggestion',e));
    }
    function draw(){
      if(!list)return;
      list.replaceChildren();suggestions.forEach((raw,i)=>{
        const item=typeof raw==='string'?{label:raw}:raw,row=put('div','mu-option');
        row.id=list.id+'-'+i;row.setAttribute('role','option');row.dataset.index=i;
        const title=put('span');title.textContent=item.label??'';row.append(title);
        if(item.description){const d=put('small');d.textContent=item.description;row.append(d)}list.append(row);
      });
      list.hidden=!expanded||!suggestions.length;
      input.setAttribute('aria-expanded',String(!list.hidden));active(-1);
    }
    if(list){
      life.on(list,'pointerdown',e=>{if(e.pointerType!=='touch')e.preventDefault()});
      life.on(list,'click',e=>{const target=e.target.closest('[data-index]');if(target&&list.contains(target))choose(Number(target.dataset.index),e)});
    }
    const set=(name,v)=>{if(v===undefined)return;if(v===false||v===null)input.removeAttribute(name);else input.setAttribute(name,String(v))};
    function update(partial={}){
      Object.assign(opt,partial);configure(input,opt);
      if(partial.placeholder!==undefined)input.placeholder=partial.placeholder;
      if(partial.value!==undefined&&!composing&&String(partial.value)!==input.value)putText(partial.value,{notify:!!partial.notify});
      if(partial.expanded!==undefined)expanded=!!partial.expanded;
      if(partial.suggestions!==undefined&&list)suggestions=Array.isArray(partial.suggestions)?partial.suggestions:[];
      if(list||opt.controls||partial.activeDescendant!==undefined){
        input.setAttribute('role','combobox');set('aria-autocomplete','list');set('aria-controls',opt.controls||list?.id||null);
        set('aria-expanded',String(expanded));set('aria-activedescendant',partial.activeDescendant);
      }
      if(list&&(partial.suggestions!==undefined||partial.expanded!==undefined))draw();
      sync();
    }
    life.on(clear,'click',e=>{putText('',{source:'clear',event:e});input.focus(FOCUS)});
    life.on(input,'input',e=>{if(!e.isComposing&&!composing)notify(meta('input',e))});
    life.on(input,'compositionstart',()=>{composing=true});
    life.on(input,'compositionend',e=>{composing=false;justEnded=Date.now();notify(meta('compositionend',e))});
    life.on(input,'keydown',e=>{
      if(e.isComposing||composing||e.keyCode===229||e.key==='Enter'&&Date.now()-justEnded<60)return;
      if(list&&!list.hidden&&['ArrowDown','ArrowUp'].includes(e.key)){e.preventDefault();const delta=e.key==='ArrowDown'?1:-1;active(selected<0?(delta>0?0:suggestions.length-1):(selected+delta+suggestions.length)%suggestions.length)}
      else if(e.key==='Enter'&&list&&!list.hidden&&selected>=0){e.preventDefault();choose(selected,e)}
      else if(e.key==='Escape'&&(opt.onCancel||list&&!list.hidden)){e.preventDefault();if(list){expanded=false;draw()}opt.onCancel?.(input.value,meta('keyboard',e,'cancel'))}
    });
    const api={element:input,input,root,focus:()=>input.focus(FOCUS),update,put:putText,sync,destroy:life.destroy};
    update(opt);mounted.set(input,api);return api;
  }
  function mount(host,kind,opts={}){
    switch(String(kind).toLowerCase()){
      case '004':case '4':case 'check':case 'checkbox':return buttonControl(host,'checkbox',opts);
      case '003':case '3':case 'switch':return buttonControl(host,'switch',opts);
      case '006':case '6':case 'slider':case 'range':return rangeControl(host,opts);
      case '025':case '25':case '026':case '26':case 'search':case 'combobox':return searchControl(host,opts);
      default:throw new TypeError('Unknown Mean control: '+kind);
    }
  }
  const api=Object.freeze({
    mount,installGesture,glyph:svgGlyph,quiet,
    createSearchField(host,{input=host.querySelector('input'),decorativeIcon=false,...o}={}){return mount(host,'search',{...o,element:input,decorativeIcon})},
    createCurveSlider(input,{onPreview,...o}={}){return mount(input.parentElement,'range',{...o,element:input,legacyNative:true,legacyPreview:onPreview})}
  });
  window.MeanControls=api;
  if(window.MeanUI)Object.assign(window.MeanUI,{mount,installGesture});
})();
