/* Mean v44: exclusive pointer ownership for real controls and inline touch feedback. */
(() => {
  'use strict';
  const page=document.documentElement,reduce=matchMedia('(prefers-reduced-motion: reduce)');
  const clamp=(n,l,h)=>Math.min(h,Math.max(l,n));
  const quiet=()=>page.classList.contains('no-motion')||reduce.matches;
  const presses=new WeakMap(),scrubs=new WeakMap();
  let active=null, keyPress=null;
  const jelly=node=>node?.getAttribute('data-mean-press')==='jelly';
  const lensFor=node=>{
    let sheet=jellyLayers.get(node);
    if(!sheet||sheet.parentNode!==node){
      sheet=document.createElement('span');sheet.className='mean-jelly-actor';sheet.setAttribute('aria-hidden','true');
      node.append(sheet);jellyLayers.set(node,sheet);
    }
    return sheet;
  };
  const jellyLayers=new WeakMap();
  // One spring for the lab and the application. Release never writes a logical value.
  function pressure(paint,clear){
    let level=0,velocity=0,raf=0,held=false,last=0,until=0;
    function stop(){cancelAnimationFrame(raf);raf=level=velocity=until=0;held=false;clear()}
    function tick(t){
      raf=0;if(quiet())return stop();
      const state=window.LabStyle?.state||window.MeanMaterial?.state,dt=clamp((t-last)/1000,.001,.034)*(state?.speed||1)/6;last=t;
      const down=held||t<until,target=down?1:0;
      const k=(down?1520:310)*(state?.elastic||100)/100,c=(down?70:19)*(state?.damping||100)/100;
      for(let j=0;j<6;j++){velocity+=((target-level)*k-velocity*c)*dt;level+=velocity*dt}
      const still=Math.abs(target-level)+Math.abs(velocity)<.005;
      if(still){level=target;velocity=0;if(!down)return stop()}
      paint(level);if(!still||!held)raf=requestAnimationFrame(tick);
    }
    function wake(){if(!raf){last=performance.now();raf=requestAnimationFrame(tick)}}
    return {stop,down(){if(quiet())return;held=true;velocity=Math.max(velocity,15*(1-level));until=performance.now()+78/(window.LabStyle?.state.speed||1);wake()},up(){held=false;wake()}};
  }
  const tactile=new WeakMap();
  function pulse(node){
    if(!tactile.has(node)){
      const compress=node.matches('button,a,summary')&&node.offsetWidth<210&&!node.matches('[role=slider],[data-mean-scrub],.lib-card,.mw-grip,.mc-rechold');
      tactile.set(node,pressure(level=>{
        if(compress)node.style.setProperty('--mu-pressure',String(level));
        const layer=jellyLayers.get(node);if(layer)layer.style.opacity=String(Math.min(1,Math.abs(level)));
      },()=>{node.style.removeProperty('--mu-pressure');jellyLayers.get(node)?.style.removeProperty('opacity')}));
    }
    return tactile.get(node);
  }
  const keyClean=()=>{
    if(!keyPress)return;
    const old=keyPress;keyPress=null;clean(old,true);
  };
  const clean=({node,lens},soft=false)=>{
    if(jelly(node)){
      if(soft&&!quiet())tactile.get(node)?.up();else tactile.get(node)?.stop();
      const sheet=jellyLayers.get(node);
      if(sheet)sheet.dataset.state=soft&&!quiet()?'release':'idle';
    }
    node.classList.remove('tc-pressed');
    node.style.removeProperty('--tc-touch-x');node.style.removeProperty('--tc-touch-y');
    lens?.classList.remove('mu-depressed');
  };
  function hint(hold,e,centerOutside=true){
    if(quiet())return;
    const {lens,node}=hold,r=lens.getBoundingClientRect();
    if(!r.width||!r.height)return;
    const x=(e.clientX-r.left)/r.width,y=(e.clientY-r.top)/r.height,out=x<0||x>1||y<0||y>1;
    node.style.setProperty('--tc-touch-x',(out&&centerOutside ? .5 : clamp(x,.08,.92))*100+'%');
    node.style.setProperty('--tc-touch-y',(out&&centerOutside ? .5 : clamp(y,.10,.90))*100+'%');
    if(jelly(node)){
      if(!hold.live){hold.live=true;pulse(node).down()}
      const sheet=lensFor(node);sheet.style.setProperty('--ac-point-x',node.style.getPropertyValue('--tc-touch-x'));
      sheet.style.setProperty('--ac-point-y',node.style.getPropertyValue('--tc-touch-y'));sheet.dataset.state='hold';
    }
    node.classList.add('tc-pressed');if(lens!==node)lens.classList.add('mu-depressed');
  }
  function meta(s,e,phase,reason){return {source:'pointer',phase,reason,event:e,pointerType:s.type,start:s.start,dx:(e?.clientX??s.x)-s.x,dy:(e?.clientY??s.y)-s.y}}
  function finish(e,commit=false,why='cancel'){
    if(!active||e?.pointerId!==undefined&&active.id!==e.pointerId)return;
    const hold=active;active=null;clean(hold,!hold.scrub&&!['disabled','disconnect','blur','hidden'].includes(why));
    if(!hold.scrub)return;
    if(hold.node.hasPointerCapture?.(hold.id))try{hold.node.releasePointerCapture(hold.id)}catch{}
    const cb=hold.scrub;
    if(commit&&hold.node.isConnected&&!disabled(hold.node,cb))cb.onCommit?.(hold.next,meta(hold,e,'commit'));
    else cb.onCancel?.(hold.start,meta(hold,e,'cancel',why));
  }
  const disabled=(node,o)=>node.disabled||node.inert||node.getAttribute('aria-disabled')==='true'||!!(typeof o?.disabled==='function'?o.disabled():o?.disabled);
  function findScrub(start){
    for(let n=start;n&&n!==document;n=n.parentNode){
      const opts=scrubs.get(n);if(opts)return [n,opts];
    }
    return [];
  }
  function touchIntent(s,dx,dy){
    const threshold=Math.max(5,s.scrub.threshold??5),travel=Math.max(dx,dy);
    if(travel<threshold)return 'tap';
    if(dy>=threshold&&dy>=dx*1.18)return 'scroll';
    if(dx>=threshold&&dx>=dy*1.25)return 'drag';
    // Diagonal movements belong to neither a tap nor a value change. Do not capture a pending intention.
    return travel>=Math.max(12,2*threshold)?'scroll':'wait';
  }
  function calc(s,e){
    const value=s.scrub.valueAt(e,s.rect);
    if(value===undefined||typeof value==='number'&&!Number.isFinite(value))return;
    if(!s.scrub.continuous&&Object.is(value,s.next)&&s.previewed)return;
    s.next=value;s.previewed=true;s.scrub.onPreview?.(value,meta(s,e,'preview'));
  }
  document.addEventListener('pointerdown',e=>{
    if(active&&!active.node.isConnected)finish(null,false,'disconnect');
    if(active||!e.isPrimary||e.button!==0)return;
    keyClean();
    const [surface,opts]=findScrub(e.target);
    if(surface){
      if(disabled(surface,opts)||typeof opts.valueAt!=='function')return;
      const start=opts.getValue?.(),s={id:e.pointerId,node:surface,lens:opts.lens||surface,rect:surface.getBoundingClientRect(),scrub:opts,start,next:start,x:e.clientX,y:e.clientY,type:e.pointerType,previewed:false,dragging:false};
      active=s;hint(s,e);opts.onStart?.(start,meta(s,e,'start'));
      if(e.pointerType!=='touch'&&!opts.tapToggles){opts.focus?.();calc(s,e)}
      return;
    }
    const node=e.target.closest?.('[data-tactile],[data-mean-press]');
    if(!node||disabled(node,presses.get(node))||quiet())return;
    const nativeControl=e.target.closest?.('input,textarea,select,a[href],[contenteditable=true]');
    if(jelly(node)&&nativeControl&&nativeControl!==node)return;
    const lens=presses.get(node)?.lens||node.querySelector('.tc-track,.tc-glyph')||node;
    active={id:e.pointerId,node,lens,x:e.clientX,y:e.clientY,type:e.pointerType};hint(active,e);
  },{capture:true,passive:true});
  document.addEventListener('pointermove',e=>{
    const s=active;if(!s||s.id!==e.pointerId)return;
    if(!s.node.isConnected||disabled(s.node,s.scrub)){finish(e,false,'disabled');return}
    const dx=Math.abs(e.clientX-s.x),dy=Math.abs(e.clientY-s.y);
    if(!s.scrub){
      const r=jelly(s.node)?s.node.getBoundingClientRect():null;
      if((s.type==='touch'&&dy>8&&dy>dx)||dx>12||dy>12||(r&&(e.clientX<r.left||e.clientX>r.right||e.clientY<r.top||e.clientY>r.bottom))) finish(e,false,'leave');
      else hint(s,e);return;
    }
    const threshold=s.scrub.threshold??5;
    if(!s.dragging){
      const intent=s.type==='touch'?touchIntent(s,dx,dy):Math.max(dx,dy)>=threshold?'drag':'wait';
      if(intent==='scroll'){finish(e,false,'scroll');return}
      if(intent==='wait'&&s.type==='touch')s.indecisive=true;
      if(intent==='drag'){s.dragging=true;try{s.node.setPointerCapture(e.pointerId)}catch{}}
    }
    if(s.dragging||s.type!=='touch'&&!s.scrub.tapToggles){hint(s,e,false);calc(s,e)}
  },{capture:true,passive:true});
  document.addEventListener('pointerup',e=>{
    const s=active;if(!s||s.id!==e.pointerId)return;
    if(s.scrub&&!disabled(s.node,s.scrub)){
      const r=s.rect,inside=e.clientX>=r.left-3&&e.clientX<=r.right+3&&e.clientY>=r.top-3&&e.clientY<=r.bottom+3;
      if(s.type==='touch'&&!s.dragging){
        const intent=touchIntent(s,Math.abs(e.clientX-s.x),Math.abs(e.clientY-s.y));
        if(intent==='drag')s.dragging=true; // A coalesced horizontal stroke can first arrive on release.
        else if(intent!=='tap'||s.indecisive||!inside){finish(e,false,'scroll');return}
      }
      if(s.scrub.tapToggles&&!s.dragging){
        if(!inside){finish(e,false,'leave');return}
        s.next=s.scrub.tapToggles(s.start);
      }else calc(s,e);
      finish(e,true);return;
    }
    finish(e,false);
  },{capture:true,passive:true});
  for(const type of ['pointercancel','lostpointercapture'])document.addEventListener(type,e=>finish(e,false,type),{capture:true,passive:true});
  document.addEventListener('scroll',()=>{if(active&&!active.scrub&&jelly(active.node))finish(null,false,'scroll')},{capture:true,passive:true});
  document.addEventListener('keydown',e=>{
    if(e.key==='Escape'){
      keyClean();if(active?.scrub){e.preventDefault();finish(null,false,'escape')}
      else if(active&&jelly(active.node))finish(null,false,'escape');
      return;
    }
    const node=e.target;
    if(active||keyPress||quiet()||e.repeat||!['Enter',' '].includes(e.key)||e.altKey||e.ctrlKey||e.metaKey||!jelly(node)||!node.matches(':focus-visible')||disabled(node))return;
    const r=node.getBoundingClientRect();keyPress={node,lens:node,key:e.key};
    hint(keyPress,{clientX:r.left+r.width/2,clientY:r.top+r.height/2});
  },true);
  document.addEventListener('keyup',e=>{if(keyPress?.key===e.key)keyClean()},true);
  document.addEventListener('focusout',e=>{if(e.target===keyPress?.node)keyClean()},true);
  window.addEventListener('blur',()=>{keyClean();finish(null,false,'blur')});
  document.addEventListener('visibilitychange',()=>{if(document.hidden){keyClean();finish(null,false,'hidden')}});
  function reduceActive(){if(quiet()){keyClean();if(active)clean(active)}}
  reduce.addEventListener('change',reduceActive);
  new MutationObserver(reduceActive).observe(page,{attributes:true,attributeFilter:['class']});
  function installGesture(node,opts={}){
    const isScrub=opts.kind==='scrub',map=isScrub?scrubs:presses,key=isScrub?'data-mean-scrub':'data-mean-press';
    const previous=map.get(node);previous?.destroy?.();
    if(opts.signal?.aborted)return {cancel(){},destroy(){}};
    const made=!node.hasAttribute(key);node.setAttribute(key,'');
    const item={...opts,cancel(){if(active?.node===node)finish(null,false,'program')},destroy(){
      if(map.get(node)!==item)return;item.cancel();map.delete(node);if(made)node.removeAttribute(key);opts.signal?.removeEventListener('abort',item.destroy);
    }};
    map.set(node,item);
    opts.signal?.addEventListener('abort',item.destroy,{once:true});
    return {cancel:item.cancel,destroy:item.destroy};
  }
  window.MeanControlEngine=Object.freeze({installGesture,quiet,clamp,pressure});
})();
