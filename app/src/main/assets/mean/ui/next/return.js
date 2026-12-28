/* Move only the visible layer. The navigation owner decides whether a release commits. */
(()=>{
 const pages=['#day>.wrap','#library','#books','#mine'];
 const capture=el=>{const values=new Map();return {set(p,v){if(!values.has(p))values.set(p,[el.style.getPropertyValue(p),el.style.getPropertyPriority(p)]);el.style.setProperty(p,v,'important')},restore(){for(const [k,[v,priority]] of values){if(v)el.style.setProperty(k,v,priority);else el.style.removeProperty(k)}}}};
 let cancelActive=null;
 function begin(item){
  cancelActive?.();if(MeanControlEngine.quiet())return null;
  const main=document.querySelector('#day'),dlg=item?.closest('dialog[open]');
  const owner=item?.matches('.mwe-dialog')?(item.querySelector('.mw-panel:not([hidden])')||item.querySelector('.mwe-slot')):item?.matches('.page-dialog')?item.querySelector('.paper-stack'):item?.matches('.mz-screen,.maf-dialog')?item.firstElementChild:item?.matches('.mc-sheet.mc-full')?item.querySelector('.mc-body'):item||main||document.querySelector('#conversation,.lab-shell');
  if(!owner||owner.closest('iframe')||owner.matches('#quick,.slot,.weekaxis,.lib-tabs')||owner.classList.contains('folding'))return null;
  const skin=capture(owner),r=owner.getBoundingClientRect(),wide=r.width>innerWidth*.72,range=Math.min(innerWidth,640),id=history.state?.meanParent;
  let under,underSkin,restoreUnder=()=>{},frame=0,shift=0,done=false;
  if(main===owner){
   const target=pages[Number.isInteger(id)?id:0],page=document.querySelector(target);
   if(page?.hidden&&!page.classList.contains('preparing')){
    const plate=document.createElement('div');plate.className='mn-peel-under';plate.setAttribute('aria-hidden','true');plate.inert=true;
    // A non-live, bounded view of the previous page prevents a second set of event listeners or IDs.
    const preview=document.createElement('div');preview.className='mn-peel-page';
    const title=document.createElement('h2');title.textContent=['日池','收藏','书桌','我的'][id]||'日池';preview.append(title);
    const list=page.querySelectorAll('h2,strong,.pref,.lib-line,.lib-caption,blockquote,.me-range,.week,.date');let count=0;
    for(const row of list){if(count>=7)break;const t=row.textContent.trim();if(!t||row.closest('[hidden]')!==page)continue;const n=document.createElement('p');n.textContent=t.slice(0,44);preview.append(n);count++}
    plate.append(preview);main.before(plate);under=plate;underSkin=capture(plate);restoreUnder=()=>plate.remove();
   }
  }
  skin.set('will-change','translate,scale');skin.set('transition','none');skin.set('transform-origin','left center');
  if(!item){skin.set('overflow-x','clip');skin.set('box-shadow','-7px 0 34px #211a1120');if(!main)skin.set('background-color','var(--mu-paper)')}
  const baseRadius=parseFloat(getComputedStyle(owner).borderTopLeftRadius)||0;
  const paint=dx=>{
   const progress=Math.max(0,Math.min(1,dx/range));shift=dx;
   skin.set('translate',`${Math.max(0,dx)*(wide?.94:.57)}px 0`);
   skin.set('scale',String(1-.057*progress));skin.set('border-radius',`${baseRadius+Math.min(33,progress*62)}px`);
   if(under){underSkin.set('translate',`${-24*(1-progress)}px 0`);underSkin.set('opacity',String(.53+progress*.47))}
  };
  const restore=()=>{if(done)return;done=true;cancelAnimationFrame(frame);skin.restore();restoreUnder();if(cancelActive===restore)cancelActive=null};
  cancelActive=restore;
  return {paint,finish(commit=false){
   if(commit||!owner.isConnected||MeanControlEngine.quiet()){restore();return}
   const start=performance.now(),x=shift;
   function tick(t){const u=Math.min(1,(t-start)/280);paint(x*(1-u)**3);if(u<1)frame=requestAnimationFrame(tick);else restore()}
   frame=requestAnimationFrame(tick);
  },abort:restore};
 }
 window.MeanReturn=Object.freeze({begin,cancel:()=>cancelActive?.()});
})();
