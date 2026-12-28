/* 002, 034/035 and 073. Hosts own storage, dates and navigation. */
(() => {
'use strict';
const {clamp,quiet}=MeanControlEngine;
const listen=(node,type,fn,signal)=>node.addEventListener(type,fn,{signal});
const focus=node=>node.focus({preventScroll:true});

// Keep the spoken value committed while a finger previews the intermediate positions.
function segment(strip,{value=0,onCommit,signal}={}){
 const buttons=[...strip.querySelectorAll('button')],count=buttons.length;
 strip.dataset.meanControl='segment';strip.setAttribute('role','radiogroup');
 strip.style.setProperty('--mc-count',count);
 function place(n){
  strip.style.setProperty('--mc-x',n);
  buttons.forEach((button,k)=>button.classList.toggle('mc-lit',k===Math.round(n)));
 }
 function update(n){
  value=n;strip.classList.remove('mc-grab');place(n);
  buttons.forEach((button,k)=>{
   button.setAttribute('role','radio');button.setAttribute('aria-checked',k===n);button.tabIndex=k===n?0:-1;
  });
 }
 function choose(n,moveFocus,source){
  const previous=value;update(n);
  if(moveFocus||strip.contains(document.activeElement))focus(buttons[n]);
  if(n!==previous)onCommit?.(n,previous,source);
 }
 const gesture=MeanControls.installGesture(strip,{kind:'scrub',signal,getValue:()=>value,continuous:true,
  valueAt(e,r){return clamp((e.clientX-r.left-4)/Math.max(1,r.width-8)*count-.5,0,count-1)},
  onStart(){if(!quiet())strip.classList.add('mc-grab')},
  onPreview(n){if(!quiet())place(n)},onCancel(){update(value)},onCommit(n){choose(Math.round(n),false,'pointer')}
 });
 buttons.forEach((b,k)=>listen(b,'click',e=>{if(!e.detail)choose(k,true,'activate')},signal));
 listen(strip,'keydown',e=>{
  if(e.isComposing||e.defaultPrevented)return;
  const n={ArrowLeft:value-1,ArrowUp:value-1,ArrowRight:value+1,ArrowDown:value+1,Home:0,End:count-1}[e.key];
  if(n===undefined)return;
  e.preventDefault();gesture.cancel();choose((n+count)%count,true,'arrow');
 },signal);
 update(value);return {update,cancel:gesture.cancel};
}

// The date key and cursor survive metric changes and midnight. Rows are local calendar days.
function heatmap(grid,{months,signal,onSelect,selectOnMove=false}={}){
 const annual=!!months;
 grid.dataset.meanControl=annual?'year-heatmap':'month-heatmap';
 grid.setAttribute('role','group');
 let rows=[],buttons=[],cursor='',selected='';
 function setCursor(key,move=false){
  const i=rows.findIndex(v=>v.key===key);
  if(i<0||buttons[i].disabled)return;
  const old=grid.querySelector('[tabindex="0"]');if(old)old.tabIndex=-1;
  const b=buttons[i];cursor=key;b.tabIndex=0;
  if(move){focus(b);b.scrollIntoView({block:'nearest',inline:'nearest'})}
 }
 function select(key){
  if(selected!==key){
   grid.querySelector('[aria-pressed="true"]')?.setAttribute('aria-pressed',false);
   selected=key;
   buttons[rows.findIndex(v=>v.key===key)]?.setAttribute('aria-pressed',true);
  }
 }
 function update(days,{today,selected:next='',cursor:preferred}={}){
  const rebuild=days.length!==rows.length||days[0]?.key!==rows[0]?.key;
  const restore=rebuild&&grid.contains(document.activeElement);
  rows=days;
  if(rebuild){
   const first=(days[0].d.getDay()+6)%7,labels=[];
   let last=-3;
   buttons=days.map(({d,key},i)=>{
    const button=document.createElement('button');button.type='button';button.tabIndex=-1;
    button.dataset.day=key;button.setAttribute('aria-pressed',false);
    if(!annual)button.textContent=d.getDate();
    if(!i)button.style[annual?'gridRow':'gridColumn']=first+1;
    if(annual&&d.getDate()===1){
     const col=Math.floor((first+i)/7);
     if(col-last>=3){const m=document.createElement('span');m.textContent=`${d.getMonth()+1}月`;m.style.gridColumn=col+1;labels.push(m);last=col}
    }
    return button;
   });
   const headings=annual?[]:[...'一二三四五六日'].map(w=>{const s=document.createElement('span');s.textContent=w;s.setAttribute('aria-hidden','true');return s});
   months?.replaceChildren(...labels);grid.replaceChildren(...headings,...buttons);selected='';
  }
  days.forEach(({key,level,title,disabled},i)=>{
   const b=buttons[i];
   if(b.title!==title){b.title=title;b.setAttribute('aria-label',title)}
   if(b.dataset.l!==String(level)){b.dataset.l=level;b.dataset.level=level}
   if(b.disabled!==!!disabled)b.disabled=!!disabled;
   if(key===today){if(!b.hasAttribute('aria-current'))b.setAttribute('aria-current','date')}
   else b.removeAttribute('aria-current');
  });
  select(next);
  if(rebuild||preferred){
   const fallback=days.find(d=>!d.disabled)?.key,key=preferred||cursor;
   setCursor(days.some(v=>v.key===key&&!v.disabled)?key:fallback,restore);
  }
 }
 function choose(b){
  if(!b?.dataset.day||b.disabled)return;
  setCursor(b.dataset.day,true);select(cursor);onSelect?.(cursor,b);
 }
 listen(grid,'click',e=>choose(e.target.closest('button')),signal);
 listen(grid,'keydown',e=>{
  if(e.defaultPrevented||e.isComposing||e.keyCode===229)return;
  const index=buttons.indexOf(e.target);if(index<0)return;
  const step={ArrowLeft:annual?-7:-1,ArrowRight:annual?7:1,ArrowUp:annual?-1:-7,ArrowDown:annual?1:7,Home:-rows.length,End:rows.length}[e.key];
  if(!step)return;
  e.preventDefault();const first=buttons.findIndex(b=>!b.disabled),last=buttons.findLastIndex(b=>!b.disabled);
  const b=buttons[clamp(index+step,first,last)];if(!b||b.disabled)return;
  if(selectOnMove)choose(b);else setCursor(b.dataset.day,true);
 },signal);
 return {update,setCursor,select,get cursor(){return cursor}};
}

// Orthographic projection. Only the plane rotates. The reflection and light stay still.
function renderer(canvas){
 const ctx=canvas.getContext('2d');if(!ctx)return null;
 const N=canvas.width,frame=ctx.createImageData(N,N),bits=frame.data,planes=new Float32Array(N*N*4);
 for(let i=0;i<N*N;i++){
  const x=((i%N)+.5-N/2)/(N/2-1),y=(Math.floor(i/N)+.5-N/2)/(N/2-1),r=x*x+y*y;
  if(r>=1)continue;
  const z=Math.sqrt(1-r),k=4*i,light=Math.max(0,-.46*x-.64*y+.61*z),rim=(1-z)**3;
  const glint=Math.exp(-(((x+.354)*.79-(y+.62)*.61)**2/.096+((y+.62)*.79+(x+.354)*.61)**2/.009));
  const reflection=Math.exp(-((y-.735+.12*x*x)**2/.016+(x-.27)**2/.54));
  planes[k]=x*.931-y*.365;planes[k+1]=z;
  planes[k+2]=10+42*light+94*glint+rim*107+26*reflection;
  planes[k+3]=159+77*light+z*25+glint*38+rim*71+35*reflection;
  bits[k+3]=Math.min(255,(1-r)*18300);
 }
 return angle=>{
  const a=Math.cos(angle+1.1),b=Math.sin(angle+1.1);
  for(let k=0;k<bits.length;k+=4){
   if(!bits[k+3])continue;
   const edge=planes[k+1]*a-planes[k]*b,w=clamp(.5+edge*78,0,1);
   const lum=planes[k+2]+w*(planes[k+3]-planes[k+2])+(Math.abs(edge)<.008?13:0);
   bits[k]=lum+3*w;bits[k+1]=lum+1;bits[k+2]=lum+2-8*w;
  }
  ctx.putImageData(frame,0,0);
 };
}
function globe(sphere,{controls,signal,motion={},onCommit,active=true}={}){
 const pi=Math.PI,canvas=sphere.querySelector('canvas'),reduced=()=>motion.reduced||quiet();
 let angle=0,goal=0,side=0,velocity=0,paint,raf=0,previous=0,origin,dragging=false;
 sphere.dataset.meanControl='globe';
 function stop(){cancelAnimationFrame(raf);raf=0}
 function draw(){
  if(!active||document.hidden)return;
  if(paint===undefined){paint=renderer(canvas);sphere.classList.toggle('no-canvas',!paint)}
  paint?.(angle);
 }
 function sync(){
  controls.forEach((b,k)=>b.setAttribute('aria-pressed',k===side));
  sphere.dataset.side=side;sphere.setAttribute('aria-label',`当前${side?'输出':'输入'}，切换到${side?'输入':'输出'}`);
 }
 function finish(){stop();angle=goal=side*pi;velocity=0;draw()}
 function frame(now){
  raf=0;
  if(reduced()||!active||document.hidden){finish();return}
  const dt=clamp((now-previous)/1000,.001,.035)*(motion.speed||1)/6;previous=now;
  for(let i=0;i<6;i++){velocity+=(161*(motion.elasticity||1)*(goal-angle)-19*(motion.damping||1)*velocity)*dt;angle+=velocity*dt}
  if(Math.abs(velocity)+Math.abs(goal-angle)<.003){finish();return}
  draw();raf=requestAnimationFrame(frame);
 }
 function turn(n){
  stop();goal=n*pi;const next=Math.abs(n)%2;
  if(next!==side){side=next;sync();onCommit?.(side)}
  if(!active||document.hidden||reduced()||Math.abs(goal-angle)+Math.abs(velocity)<.003)finish();
  else{previous=performance.now();raf=requestAnimationFrame(frame)}
 }
 const nearest=(n,at)=>Math.round((at/pi-n)/2)*2+n;
 const release=()=>{dragging=false;sphere.classList.remove('pressed')};
 const gesture=MeanControls.installGesture(sphere,{kind:'scrub',signal,disabled:()=>!active,continuous:true,getValue:()=>side,
  onStart(_,m){stop();dragging=true;velocity=0;origin={angle,x:m.event.clientX,t:m.event.timeStamp};if(!reduced())sphere.classList.add('pressed')},
  tapToggles:()=>null,
  valueAt(e){return e.clientX},
  onPreview(x,m){
   const dt=m.event.timeStamp-origin.t;
   if(dt>0&&x!==origin.x){velocity=clamp(.38*velocity+.62*(x-origin.x)*31/dt,-22,22);origin.x=x;origin.t=m.event.timeStamp}
   if(!reduced()){angle=origin.angle+m.dx*.031;if(!raf)raf=requestAnimationFrame(()=>{raf=0;draw()})}
  },
  onCommit(x,m){
   release();if(x===null){turn(nearest(1-side,angle));return}
   if(m.event.timeStamp-origin.t>75)velocity=0;
   const position=origin.angle+m.dx*.031;
   // A short reversal or a vertical stroke must not become a tap.
   if(Math.abs(m.dx)<10){velocity=0;turn(nearest(side,angle));return}
   turn(Math.round((position+clamp(velocity*.086,-.98,.98))/pi));
  },
  onCancel(){release();velocity=0;turn(nearest(side,angle))}
 });
 function choose(n){if(!active)return;gesture.cancel();velocity=0;turn(nearest(n,angle))}
 controls.forEach((button,k)=>listen(button,'click',()=>choose(k),signal));
 listen(sphere,'click',e=>{if(!e.detail)choose(1-side)},signal);
 listen(sphere,'keydown',e=>{if(e.key==='ArrowLeft'||e.key==='ArrowRight'){e.preventDefault();choose(Number(e.key==='ArrowRight'))}},signal);
 function update(value){if(dragging)gesture.cancel();side=value;sync();finish()}
 function visible(shown){active=shown;if(dragging)gesture.cancel();finish()}
 listen(document,'visibilitychange',()=>visible(active),signal);
 signal?.addEventListener('abort',stop,{once:true});sync();draw();
 return {update,visible};
}
window.MeanDeskControls=Object.freeze({segment,heatmap,globe});
})();
