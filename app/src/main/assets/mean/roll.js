window.MeanRoll=(()=>{
 'use strict';
 // A reel contains only the new digit as selectable text. The old face is painted by CSS.
 const counters=new WeakMap();
 function roll(node,value,{duration=290,direction=0}={}){
  const next=String(value),old=node.textContent;
  if(old===next)return;
  const now=performance.now(),prev=counters.get(node);
  counters.set(node,{time:now});
  if(!old||!node.isConnected||(window.LabStyle?.quiet??document.documentElement.classList.contains('no-motion'))||!duration||!/\d/.test(old)||!/\d/.test(next)){
   node.textContent=next;return;
  }
  const digits=s=>s.match(/\d+(?:\.\d+)?/g)||[],a=digits(old),b=digits(next);
  const fast=prev&&now-prev.time<90;
  const ms=(fast?Math.min(duration,108):duration)/(window.LabStyle?.state.speed||1);
  if(!direction&&next.includes(':')&&old.includes(':')){const n=a.findIndex((v,i)=>v!==b[i]);if(n!==-1)direction=Math.sign(Number(b[n])-Number(a[n]))}
  const line=document.createElement('mean-number');let index=0,offset=0,changed=0;
  const queue=[];
  for(const match of next.matchAll(/\d+(?:\.\d+)?/g)){
   const token=b[index],prior=a[index]||'',sign=direction||Math.sign(Number(token)-Number(prior))||1;
   const decimal=s=>s.includes('.')?s.indexOf('.'):s.length;
   line.append(next.slice(offset,match.index));
   for(let i=0;i<token.length;i++){
    const current=token[i],was=prior[i+decimal(prior)-decimal(token)];
    if(current==='.'||current===was){line.append(current);continue}
    const cell=document.createElement('mean-digit'),reel=document.createElement('mean-reel');
    reel.textContent=current;reel.dataset.prev=was||'';reel.style.setProperty('--dir',sign);
    cell.append(reel);line.append(cell);queue.push({reel,sign});changed++;
   }
   offset=match.index+token.length;index++;
  }
  if(!changed){node.textContent=next;return}
  line.append(next.slice(offset));node.replaceChildren(line);
  queue.forEach(({reel,sign},i)=>{
   const delay=fast?0:Math.min(i*12,42)/(window.LabStyle?.state.speed||1);
   const animation=reel.animate([{transform:`translateY(${sign*100}%)`},{transform:'translateY(0)'}],
    {duration:ms,delay,fill:'backwards',easing:'cubic-bezier(.18,.76,.27,1)'});
   animation.onfinish=()=>{if(!--changed&&node.firstChild===line&&node.textContent===next)node.textContent=next};
  });
 }
 return roll;
})();
