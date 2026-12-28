/* One back action per user intent. A transient history entry protects the underlying document.
   File import, expanded agent workspaces and lab focus already own their history. */
(()=>{
 'use strict';
 const q=s=>document.querySelector(s),state=()=>history.state||{};
 const token='meanOverlay', origin=location.href.split('#')[0];
 let marker=false,removing=false,scheduled=0,ignoreClick=false,gesture=null,rev=0,prior=null;
 let returnTimer=0;
 const own=()=>state()[token]===origin;
 const lastDialog=()=>{const dialogs=[...document.querySelectorAll('dialog[open]:not(.mc-sheet:not(.mc-full))')];return dialogs.find(d=>d.contains(document.activeElement))||dialogs.at(-1)};
 function target(){
  const d=lastDialog(),agent=q('#conversation')?.mean44Handle,layer=agent?.backTarget?.(),shelf=window.savedPage;
  if(d?.classList.contains('mn-dialog'))return {node:d,close:()=>cancel(d)};
  if(d?.matches('.mwe-dialog,.maf-dialog'))return {node:d,close:()=>cancel(d)};
  if(d?.id==='focusLab'||d?.matches('.mz-screen'))return {node:d,native:true,close:()=>cancel(d)};
  if(d?.id==='saveDetail'&&shelf?.backTarget?.())return {node:shelf.backTarget(),close:shelf.back};
  if(layer&&(!d||d.contains(layer)||layer.contains(d)))return {node:layer,native:!!state().mean45Work&&layer.classList.contains('g-expanded'),close:agent.back};
   if(d)return {node:d,close:()=>cancel(d)};
   const page=q('.page.active:not([data-page="home"])');
   if(page)return {node:page,native:true,close:()=>window.B.handleBack()};
  if(shelf?.backTarget?.())return {node:shelf.backTarget(),close:shelf.back};
  const quick=q('#quick.open');if(quick&&!quick.inert)return {node:quick,close(){if(quick.querySelector('input')===document.activeElement)document.activeElement.blur();else q('button.add').click()}};
  const slot=q('#day .wrap:not([hidden]) .slot:not([hidden])');if(slot)return {node:slot,close:()=>window.MeanDayView?.dismiss()};
  const week=q('#day .wrap:not([hidden]) .weekaxis:not([hidden])');if(week)return {node:week,close:()=>q('button.week').click()};
  const tools=q('#tools:not([hidden])');if(tools)return {node:tools,close:()=>q('#done')?.click()};
  return null;
 }
 function cancel(d){if(!d.open)return;const event=new Event('cancel',{cancelable:true});if(d.dispatchEvent(event)&&d.open)d.close()}
 function anchor(){return q('#agentReturn')||q('.lab-shell a.wordmark')}
 function commitDistance(width){return Math.min(94,width*.22)}
 function commit(dx,width,speed){return dx>commitDistance(width)||(dx>42&&speed>.52)}
 function home(){return q('#day')&&!q('#day .wrap:not([hidden])')}
 function fallback(){
  const link=anchor();if(link){link.click();return true}
  if(home()){
   if(state().meanVisited)history.back();else q('.controls button')?.click();return true;
  }
  return false;
 }
 function back(){const item=target();if(!item)return fallback();item.close();schedule();return true}
 function sync(){
   scheduled=0;if(window.B?.native||removing||document.visibilityState==='hidden')return;
  const item=target();if(item?.node.closest('.folding,.fold')||item?.native||state().mean45Work||state().meanFileDesk||state().meanLabFocus&&!item)return;
  if(item){
   if(!own()){
    try{history.pushState({...state(),[token]:origin},'');marker=true}catch{marker=false}
   }else marker=true;
   prior=item.node;
  }else if(own()&&marker){
   // Avoid racing immediate reload, entering another sheet or leaving via a link.
   if(!returnTimer)returnTimer=setTimeout(()=>{
    returnTimer=0;if(target()||!own()||!marker||document.hidden)return;
    removing=true;marker=false;prior=null;history.back();
   },90);
  }else{prior=null;marker=false}
 }
 function schedule(){if(!scheduled)scheduled=requestAnimationFrame(sync)}
 window.addEventListener('popstate',e=>{
  clearTimeout(returnTimer);returnTimer=0;
  if(removing){removing=false;e.stopImmediatePropagation();schedule();return}
  const item=target();if(item?.native||item?.node?.id==='focusLab')return;
  if(marker&&!own()&&prior&&item){
   marker=false;prior=null;e.stopImmediatePropagation();item.close();
   // An inner menu may have closed, leaving its editor open. Re-arm after it settles.
   const id=++rev;setTimeout(()=>{if(id===rev)schedule()},240);
  }else if(own()&&!item&&!state().meanFileDesk&&!state().mean45Work&&!state().meanLabFocus){
   // Skip old transient markers left behind by a trip to a different document.
   marker=true;schedule();
  }else schedule();
 },true);
 document.addEventListener('click',e=>{
  if(ignoreClick&&e.detail){e.preventDefault();e.stopImmediatePropagation();ignoreClick=false;return}
  if(e.target.closest?.('#agentReturn,.lab-shell .wordmark')&&!e.altKey&&!e.ctrlKey&&!e.metaKey&&!e.shiftKey&&target()){
   e.preventDefault();e.stopImmediatePropagation();back();return;
  }
  schedule();
 },true);
 document.addEventListener('keydown',e=>{
  if(e.defaultPrevented||e.isComposing||e.keyCode===229||e.repeat)return;
  if((e.altKey&&e.key==='ArrowLeft')||e.key==='BrowserBack'){
   if(target()||anchor()||home()){e.preventDefault();e.stopImmediatePropagation();back()}
  }
 },true);
 window.addEventListener('keydown',e=>{
  if(e.key!=='Escape'||e.defaultPrevented||e.isComposing||e.keyCode===229||e.repeat)return;
  // A modal's native cancel event must be allowed to reach its owner.
  if(!lastDialog()&&target()){e.preventDefault();back()}
 });
 function reset(commit=false){const g=gesture;gesture=null;g?.surface?.finish(commit===true);document.documentElement.classList.remove('mu-swiping');document.querySelectorAll('.mu-edge-note').forEach(n=>n.remove())}
 document.addEventListener('pointerdown',e=>{
  ignoreClick=false;if(!e.isPrimary){reset();return}window.MeanReturn?.cancel();
  if(e.button!==0||e.clientX>24||e.clientX<0||e.target.closest('input,textarea,select,button,a,video,[contenteditable=true],[role=slider],[data-mean-scrub],.demo,.scale,.track,.orb,.lib-grip,.lib-tabs,.heat-scroll,.mw-rail,.lib-seek,.mc-ribbons,.mw-grip,[data-no-edge]'))return;
  const item=target();if(!item&&!anchor()&&!home())return;
  if(e.pointerType==='mouse'&&e.target.closest('p,pre,blockquote'))return;
   gesture={id:e.pointerId,x:e.clientX,y:e.clientY,start:performance.now(),item:item?.node,active:false};
 },{capture:true,passive:true});
 document.addEventListener('pointermove',e=>{
  const g=gesture;if(!g||g.id!==e.pointerId)return;
  const x=e.clientX-g.x,y=Math.abs(e.clientY-g.y);
  if(!g.active){if(y>9&&y>Math.abs(x)||x< -4){reset();return}if(x<11||x<y*1.45)return;
   g.active=true;document.documentElement.classList.add('mu-swiping');
   g.surface=window.MeanReturn?.begin(g.item);g.startX=0;g.sample=g.start;
   try{e.target.setPointerCapture(e.pointerId)}catch{}
   const n=g.node=document.createElement('div');n.className='mu-edge-note';n.setAttribute('aria-hidden','true');n.innerHTML='<svg width="20" height="20" viewBox="0 0 24 24"><path d="M15 5l-7 7 7 7" stroke="currentColor" stroke-width="2" fill="none" stroke-linecap="round" stroke-linejoin="round"/></svg>';
   (lastDialog()||document.body).append(n);n.style.top=`${Math.max(35,Math.min(innerHeight-38,g.y))}px`;
  }
  if(e.cancelable)e.preventDefault();const dx=Math.max(0,x);
  g.surface?.paint(dx);const now=performance.now();
  if(now-g.sample>=32){g.velocity=(dx-g.startX)/(now-g.sample);g.startX=dx;g.sample=now}
  const ready=dx>commitDistance(innerWidth);g.node.classList.toggle('ready',ready);
  g.node.style.translate=`${MeanControlEngine.quiet()?6:Math.min(76,dx*.53)-23}px -50%`;
 },{capture:true,passive:false});
 document.addEventListener('pointerup',e=>{
  const g=gesture;if(g?.id!==e.pointerId)return;
  if(!g.active){reset();return}ignoreClick=true;const x=e.clientX-g.x,now=performance.now();
  const speed=now-g.sample>95?0:g.velocity??x/Math.max(1,now-g.start);
  const accepted=g.item===target()?.node&&speed>-.28&&commit(x,innerWidth,speed);
  reset(accepted);if(accepted)back();
 },true);
 window.addEventListener('pointercancel',reset,true);window.addEventListener('blur',reset);
 window.addEventListener('lostpointercapture',e=>{if(gesture?.id===e.pointerId)reset()},true);
  window.addEventListener('pagehide',()=>{clearTimeout(returnTimer);returnTimer=0;reset(true);window.MeanReturn?.cancel()});
 function init(){
  // An open page restored by refresh has no live overlay from the previous instance.
  if(own()){const s={...state()};delete s[token];history.replaceState(s,'')}
  new MutationObserver(records=>{if(records.some(r=>r.type==='attributes'||[...r.addedNodes,...r.removedNodes].some(n=>n.nodeType===1&&n.matches('dialog,[role=dialog],.g-reset-check,.g-record-edit,[popover]'))))schedule()}).observe(document.body,{childList:true,subtree:true,attributes:true,attributeFilter:['open','inert','hidden','aria-expanded','popover']});
  for(const ev of ['beforetoggle','toggle','close','focusin','fullscreenchange'])document.addEventListener(ev,schedule,true);
  window.addEventListener('pageshow',schedule);schedule();
 }
 document.addEventListener('DOMContentLoaded',init,{once:true});
 window.MeanBack=Object.freeze({back,target,sync:schedule,commit});
})();
