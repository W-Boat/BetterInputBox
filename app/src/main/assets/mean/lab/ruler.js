(()=>{
'use strict';
const bound=(n,lo,hi)=>Math.max(lo,Math.min(hi,n));
const pad=n=>String(n).padStart(2,'0');
const clock=m=>`${pad(Math.floor(m/60))}:${pad(m%60)}`;
const text=(tag,s,cls='')=>{const n=document.createElement(tag);n.className=cls;n.textContent=s;return n};
Lab.register(33,'双指缩放，横拖选时',(el,api)=>{
 el.innerHTML=`<div class="mi mi-ruler"><div class="mi-zoom"><output></output><div class="gel"><button aria-label="缩小">${api.icon('minus',16)}</button><button aria-label="放大">${api.icon('plus',16)}</button></div></div><div class="mi-axis" role="slider" aria-label="时间" tabindex="0"><div class="mi-ticks"></div><span class="mi-pin"></span><div class="mi-hours"></div></div></div>`;
 const axis=el.querySelector('.mi-axis'),pin=el.querySelector('.mi-pin'),out=el.querySelector('output'),hours=axis.lastChild,[minus,plus]=el.querySelectorAll('button'),ticks=Array.from({length:96},()=>axis.firstChild.appendChild(text('i','')));
 let span=1440,start=0,m=Number(el.dataset.minutes||0),pinch=null;const points=new Map();
 const hourLabels=Array.from({length:7},()=>hours.appendChild(text('span','')));
 el.setMinutes=value=>{m=value;start=0;span=1440;draw()};
 function draw(){m=bound(m,0,1439);if(el.dataset.minutes!==String(m)){el.dataset.minutes=String(m);el.onMinutes?.(m)}const f=(m-start)/span;api.roll(out,clock(m),{duration:110});pin.style.left=f*100+'%';axis.setAttribute('aria-valuemin',start);axis.setAttribute('aria-valuemax',start+span);axis.setAttribute('aria-valuenow',m);axis.setAttribute('aria-valuetext',clock(m));minus.disabled=span===1440;plus.disabled=span===360;
 ticks.forEach((b,i)=>{const x=start+i*span/96,d=Math.min(1,Math.abs(i-f*96)/10),near=(Math.cos(d*Math.PI)+1)/2,blue=false,green=false;const h=blue||green?68:i%4?17:30;b.style.height=h+near*(90-h)+'%';b.style.background=blue?'var(--blue)':green?'var(--green)':near>.75?'var(--ink)':''});
 const s=String(start)+'/'+span;if(hours.dataset.window!==s){hours.dataset.window=s;hourLabels.forEach((node,i)=>api.roll(node,pad((start+i*span/6)/60),{duration:160}))}}
 function zoom(next,at=.5,anchor=start+at*span){span=bound(next,360,1440);start=bound(Math.round((anchor-at*span)/60)*60,0,1440-span);m=bound(m,start,start+span);draw()}
 minus.onclick=()=>zoom(span*2,(m-start)/span,m);plus.onclick=()=>zoom(span/2,(m-start)/span,m);
 function point(e){const r=axis.getBoundingClientRect();points.set(e.pointerId,bound((e.clientX-r.left)/r.width,0,1));const [a,b]=points.values();if(b===undefined){m=Math.round((start+a*span)/5)*5;draw();return}const dist=Math.abs(b-a),at=(a+b)/2;if(!pinch)pinch={dist:Math.max(.01,dist),span,anchor:start+at*span};const factor=dist/pinch.dist;zoom(pinch.span*(factor>1.27?.5:factor<.77?2:1),at,pinch.anchor)}
 axis.onpointerdown=e=>{if(e.button!==0||points.size>=2)return;axis.setPointerCapture(e.pointerId);point(e)};axis.onpointermove=e=>{if(points.has(e.pointerId))point(e)};axis.onlostpointercapture=axis.onpointercancel=axis.onpointerup=e=>{points.delete(e.pointerId);pinch=null};axis.onkeydown=e=>{const n={ArrowRight:5,ArrowLeft:-5,Home:-1440,End:1440}[e.key];if(n){e.preventDefault();m=bound(m+n,start,start+span);draw()}};draw();
});
})();
