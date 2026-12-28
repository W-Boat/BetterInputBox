/* Material is shared by choice. Private Lab gestures never implicitly change the main app. */
window.MeanMaterial=(()=>{
 'use strict';
 const key='mean.material.v1',root=document.documentElement;
 const bounds={glass:[0,100,65],shine:[0,100,75],elastic:[50,150,100],damping:[50,150,100],speed:[.5,1.5,1]};
 const normalize=data=>Object.fromEntries(Object.entries(bounds).map(([name,[lo,hi,def]])=>[name,Number.isFinite(data?.[name])?Math.max(lo,Math.min(hi,data[name])):def]));
 function read(){try{return normalize(JSON.parse(localStorage.getItem(key)))}catch{return normalize()}}
 const state=read();
 function paint(){
  const dark=root.dataset.tone==='dark';
  root.style.setProperty('--alpha',String(1-state.glass/100));root.style.setProperty('--tempo',String(1/state.speed));
  root.style.setProperty('--mu-rim',`rgb(255 255 255 / ${state.shine/(dark?620:100)})`);
  root.style.setProperty('--mu-shine',`rgb(255 255 249 / ${state.shine/(dark?230:100)})`);
  const bounce=Math.max(.92,Math.min(1.85,1.34+.005*(state.elastic-state.damping)));
  root.style.setProperty('--spring',`cubic-bezier(.22,${bounce},.35,1)`);
 }
 function save(values){try{localStorage.setItem(key,JSON.stringify(normalize(values)));return true}catch{return false}}
 function refresh(){Object.assign(state,read());paint()}
 if(document.currentScript.dataset.scope!=='lab'){
  paint();window.addEventListener('pageshow',refresh);window.addEventListener('storage',e=>{if(!e.key||e.key===key)refresh()});
  new MutationObserver(paint).observe(root,{attributes:true,attributeFilter:['data-tone']});
 }
 return Object.freeze({read,save,state,normalize});
})();
