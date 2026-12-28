/* Mean Next · Lab 028, 065, 075 and pointer capture from 018. The journal owns text and commits. */
Lab.register(28,'换行可扩展纸面',(el,api)=>{
 el.innerHTML=`<div class="mi mi-grow"><div class="mi-slip paper"><div class="mi-caption">${api.icon('pen',17)}随手记<output></output></div><textarea aria-label="随手记正文" rows="1" maxlength="300000" placeholder="此刻在想什么？"></textarea><button class="ico-btn" aria-label="收好笔记">${api.icon('check',18)}</button></div></div>`;
 const q=el.querySelector('textarea'),count=el.querySelector('output'),slip=el.querySelector('.mi-slip');let h=0;
 function size(){const start=slip.getBoundingClientRect().top;q.style.height='auto';q.style.height=Math.min(144,q.scrollHeight)+'px';if(h&&h!==q.offsetHeight){slip.getAnimations().forEach(a=>a.cancel());const delta=start-slip.getBoundingClientRect().top;api.animate(slip,[{clipPath:`inset(${Math.max(0,delta)}px 0 0 round 21px)`},{clipPath:'inset(0 0 0 round 21px)'}],{duration:215,easing:'ease-out'})}h=q.offsetHeight}
 el.resizeNote=size;
});
(() => {
  'use strict';
  const clamp = (n, a, b) => Math.min(b, Math.max(a, n));
  function mount(el, className, content) {
    el.innerHTML = `<div class="fb-root ${className}">${content}</div>`;
    return s => el.querySelector(s);
  }
  Lab.register(65, '轻点开始或停止', (el,api) => {
    const $=mount(el,'fb-balls',`<button aria-label="播放加载动画">
      <svg viewBox="0 0 128 72" aria-hidden="true">
        <circle class="fb-yin" fill="currentColor"/><circle class="fb-yang" fill="var(--paper)" stroke="currentColor" stroke-width="1.8"/>
      </svg></button>`);
    const btn=$('button'),black=$('.fb-yin'),white=$('.fb-yang');
    function ball(node,x,y,r){node.setAttribute('cx',x);node.setAttribute('cy',y);node.setAttribute('r',r)}
    function draw(t){
      const dx=26*Math.cos(t),dy=3*Math.sin(2*t),merge=1-clamp(Math.abs(dx)/19,0,1);
      // A pearl sinks into the dark disc, leaving one small centred inlay at the crossover.
      const smooth=merge*merge*(3-2*merge);
      ball(black,64-dx,36+dy,15+smooth*3);
      ball(white,64+dx,36-dy,14-smooth*7.5);
    }
    let frame=0,last=0,progress=0,playing=false,rest;
    function status(on){
      playing=on;btn.setAttribute('aria-label',on?'停止加载':'播放加载动画');btn.setAttribute('aria-pressed',on);el.dataset.state=on?'loading':'idle';
    }
    function tick(now){
      progress+=Math.max(0,now-last)*api.speed;last=now;
      if(progress>=3600||api.reduced){stop();return}
      draw(Math.PI*2*progress/1800);frame=requestAnimationFrame(tick);
    }
    function stop(){clearTimeout(rest);cancelAnimationFrame(frame);status(false);draw(0)}
    btn.onclick=()=>{
      if(playing){stop();return}
      status(true);last=performance.now();progress=0;
      if(api.reduced){draw(1.56);rest=api.timeout(stop,850);return}
      frame=requestAnimationFrame(tick);
    };
    stop();api.cleanup(()=>cancelAnimationFrame(frame));
  });
})();
(() => {
'use strict';
// Each illustration owns its paint servers, even when an enlarged copy is mounted.
let serial = 0;
const uid = () => 'mean-sig-' + ++serial;
const clamp = (x,lo,hi) => Math.max(lo,Math.min(hi,x));
const art = (box,lines,cls='') => `<svg class="${cls}" viewBox="${box}" aria-hidden="true" fill="none" stroke="currentColor" stroke-linecap="round" stroke-linejoin="round">${lines}</svg>`;
const root = (el,markup) => {
  el.innerHTML=`<div class="sig sig-${el.dataset.id}">${markup}</div>`;
  const host=el.firstElementChild;
  return [host,s=>host.querySelector(s)];
};
Lab.register(75,'轻点小猫摸摸头',(el,api)=>{
  const modes=['阅读','写作','加载','休息'];
  const [host,$]=root(el,`<button class="sig-kitten" aria-label="摸摸小猫">${art('0 0 238 156',`
  <circle cx="147" cy="76" r="63" fill="var(--sun)" opacity=".2" stroke="none"/>
  <g stroke-width="1.9"><path d="M8 135q110 3 220-2M48 143l45 1m57-1h28M28 133q1-27-10-42m10 34 13-25M203 133q-1-19 13-45"/>
  <path fill="currentColor" d="M24 109q-15-3-12-24 11 9 12 24Zm11 4q-3-14 11-21 2 11-11 21Zm-9 13Q12 124 9 113q11-2 17 13Zm179-6q-11-6-10-21 13 6 10 21Zm6-17q-1-14 12-23 1 13-12 23Zm-6 21q6-16 21-19-3 14-21 19Z"/>
  <path class="sig-wag" stroke-width="11" d="M149 121q53 5 38-35"/>
  <path fill="currentColor" d="M56 120q6-44 53-49 58-2 73 54Z"/>
  <g class="sig-head"><path fill="var(--paper)" d="M61 94Q48 78 61 56L65 19Q66 13 72 17L99 35Q117 32 130 36L158 17Q165 14 165 21L168 55Q187 84 162 100Q143 111 108 108Q72 107 61 94Z"/>
  <path fill="currentColor" d="m61 56 4-36q1-8 7-3l26 18Q89 61 61 56Zm69-20 28-19q7-3 7 4l3 34q-31 5-38-19Z"/>
  <path class="sig-eyes" stroke-width="5.4" d="M92 68v4m41-4v4"/><path class="sig-shut" d="M83 71q9 8 17 0m25 0q9 8 17 0"/>
  <path stroke-width="2.4" d="M108 79q5 6 8 0 3 6 8 0M72 79l-18-2m19 8-16 4m96-11 18-3m-17 9 16 3"/>
  <path stroke="var(--sun)" stroke-width="3.5" opacity=".55" d="m82 81-2 4m8-4-2 4m54-4-2 4m8-4-2 4"/></g>
  <g class="sig-volume" fill="var(--paper)"><path d="M47 127v-27q37-6 67 8 29-13 70-8v29q-41-2-70 7-32-9-67-5Z"/><path d="M52 122V95q36-2 62 13 31-16 65-13v27q-37-1-65 10-20-10-62-10Zm62-14v24"/><path stroke-width="1.2" d="m84 105 18 4m-19 1 13 3m32-3 16-4m-16 9 22-6"/></g>
  <path fill="var(--paper)" d="M60 107q0-14 14-12 13 1 11 13-1 6-13 5-11 0-12-6Zm7 2v3m7-3v3M146 106q1-12 14-10 13 1 11 12-1 6-13 5-11-1-12-7Zm7 3v3m7-3v3"/>
  <g class="sig-pencil"><path fill="var(--paper)" d="m129 125 3-11 39-41 7 6-40 42Z"/><path d="m133 114 5 7m-9 4 2-5 3 3Z" fill="currentColor"/><path stroke-width="1.2" d="m138 114 34-36"/></g>
  <path class="sig-zzz" d="m170 16 9-1-8 10h11m9-16 14-2-12 14 14-1m-23 14h6l-5 6h8"/>
  <g class="sig-dots" fill="currentColor"><circle cx="101" cy="17" r="2"/><circle cx="115" cy="14" r="2"/><circle cx="129" cy="17" r="2"/></g>
  <path class="sig-love" fill="var(--sun)" d="M113 26Q92 13 104 6q5-3 10 4 5-8 11-3 9 8-12 19Z"/></g>`)} </button>
  <div class="sig-dual gel">${modes.map(label=>`<button>${label}</button>`).join('')}</div>`);
  const keys=[...host.querySelectorAll('.sig-dual button')];let timer;
  function select(i){
    host.dataset.mode=i;el.dataset.state=modes[i];keys.forEach((b,j)=>b.setAttribute('aria-pressed',i===j));
    clearTimeout(timer);
    if(i===2){
      host.querySelectorAll('.sig-dots circle').forEach((c,j)=>api.animate(c,[{opacity:.26},{opacity:1},{opacity:.26}],{duration:640,iterations:4,delay:j*85}));
      timer=api.timeout(()=>select(0),api.reduced?2400:api.ms(2820));
    }
  }
  keys.forEach((b,i)=>b.onclick=()=>select(i));
  $('.sig-kitten').onclick=()=>{
    const face=$('.sig-head');
    if(host.dataset.mode==='3')select(0);
    if(api.reduced){host.classList.add('pet');api.timeout(()=>host.classList.remove('pet'),800);return}
    api.animate(face,[{translate:'0 0'},{translate:'0 5px'},{translate:'0 -3px'},{translate:'0 0'}],{duration:480});
    api.animate($('.sig-love'),[{opacity:0,translate:'0 12px',scale:'.65'},{opacity:1,offset:.25,scale:'1.15'},{opacity:1,offset:.7,scale:'1'},{opacity:0,translate:'0 -4px'}],{duration:1000});
    api.animate($('.sig-eyes'),[{opacity:1},{opacity:0,offset:.13},{opacity:0,offset:.8},{opacity:1}],{duration:720});
    api.animate($('.sig-shut'),[{opacity:0},{opacity:1,offset:.13},{opacity:1,offset:.8},{opacity:0}],{duration:720});
  };select(0);
});
})();
(()=>{
'use strict';
const clamp=(v,min=0,max=1)=>Math.max(min,Math.min(max,v));
// Capture keeps the drag alive outside the demo. A cancelled pointer never commits.
function drag(node,axis,handle){
 let p=null;
 node.addEventListener('pointerdown',e=>{
  if(e.button!==0||!e.isPrimary||p||handle.start?.(e)===false)return;
  const origin=e[axis];p={id:e.pointerId,origin,last:origin,t:e.timeStamp,v:0,d:0};
  node.setPointerCapture(p.id);node.classList.add('ml-drag');
 });
 node.addEventListener('pointermove',e=>{
  if(e.pointerId!==p?.id)return;
  const x=e[axis];p.d=x-p.origin;
  if(e.timeStamp>p.t)p.v=clamp((x-p.last)/(e.timeStamp-p.t),-2,2);
  p.last=x;p.t=e.timeStamp;handle.move?.(p.d,e);
 });
 const end=e=>{
  if(e.pointerId!==p?.id)return;
  const {d,v,t}=p;p=null;node.classList.remove('ml-drag');handle.end(d,e.timeStamp-t>85?0:v,e.type!=='pointerup');
 };
 node.addEventListener('pointerup',end);node.addEventListener('pointercancel',end);node.addEventListener('lostpointercapture',end);
}
window.MeanSheetDrag=drag;
})();
