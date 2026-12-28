window.LabStyle=(()=>{
 const html=document.documentElement,dark=matchMedia('(prefers-color-scheme:dark)'),reduced=matchMedia('(prefers-reduced-motion:reduce)');
 const load=key=>{try{return JSON.parse(localStorage.getItem(key))||{}}catch{return {}}};
 // Agent runs the same controls as Lab, but deliberately does not read Lab's personal experiments.
 const formal=document.currentScript?.dataset.appearanceScope==='app',appKey='mean.prefs.v1',key='mean.lab.v1';
 const app=load(appKey),stored=formal?{}:load(key);
 const size=v=>[0,1,2].includes(v)?v:1;let readSize=size(app.size);
 const tone=v=>['auto','light','dark'].includes(v)?v:'auto';
 const defaults={tone:tone(app.tone),speed:1,glass:65,elastic:100,damping:100,shine:75,reduce:app.reduce===true};
 const state={...defaults,...stored,...(formal?MeanMaterial.state:MeanMaterial.normalize(stored))};
 if(!Array.isArray(state.saved))state.saved=[];
 function apply(){
  html.dataset.tone=state.tone==='auto'?(dark.matches?'dark':'light'):state.tone;
  if(formal)html.dataset.readSize=String(readSize);
  html.classList.toggle('no-motion',!!state.reduce||reduced.matches);
  html.style.setProperty('--tempo',1/state.speed);
  html.style.setProperty('--alpha',(100-state.glass)/100);
  html.style.setProperty('--edge',`rgba(255,255,255,${state.shine/(html.dataset.tone==='dark'?650:100)})`);
  html.style.setProperty('--mu-rim',`rgba(255,255,255,${state.shine/(html.dataset.tone==='dark'?620:100)})`);
  const overshoot=Math.max(.92,Math.min(1.85,1.34+.005*(state.elastic-state.damping)));
  html.style.setProperty('--spring',`cubic-bezier(.22,${overshoot},.35,1)`);
 }
 function save(){apply();if(formal)return false;try{localStorage.setItem(key,JSON.stringify(state));return true}catch{return false}}
 function syncApp(){const data=load(appKey);readSize=size(data.size);state.tone=tone(data.tone);state.reduce=data.reduce===true;apply();}
 if(formal){
  const hydrate=()=>{Object.assign(state,MeanMaterial.state);syncApp()};
  window.addEventListener('storage',e=>{if(e.key===appKey||e.key==='mean.material.v1'||e.key===null)hydrate()});
  window.addEventListener('pageshow',hydrate);
 }
 dark.addEventListener('change',apply);reduced.addEventListener('change',apply);apply();
 return {state,save,defaults,reduced,get quiet(){return html.classList.contains('no-motion')}};
})();
