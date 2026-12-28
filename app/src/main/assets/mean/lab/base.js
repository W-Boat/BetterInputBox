window.Lab=(()=>{
 const catalog=new Map(),running=new Map(),style=LabStyle;
 const groups=['基础交互','导航与空间','弹窗与反馈','输入与编辑','时间与日程','阅读与知识','写作与创作','收藏与媒体','状态与加载','Mean 专属'];
 const symbols=['tune','menu','message','pen','clock','book','feather','image','refresh','star'];
 const titles=['果冻按钮','液态分段选择器','磁吸开关','软边复选框','单选圆点','无级滑动条','双端范围选择器','数字步进器',
 '悬浮工具栏','折叠导航栏','边缘抽屉','页码指示器','面包屑导航','全局返回手势','悬浮返回顶部','章节快速定位器',
 '叠页弹窗','可拖动半屏面板','轻量确认气泡','动态 Toast','顶部通知胶囊','长按上下文菜单','进度提示气泡','撤销操作条',
 '可展开搜索框','搜索建议面板','标签输入器','自动增高输入框','文字选择工具栏','数字滚轮选择器','文件拖入区域','语音输入胶囊',
 '日尺','月历热力图','年度热力图','时间范围拉伸器','环形时间选择器','专注计时器','倒计时组件','日程拖拽卡片',
 '书签丝带','阅读进度尺','页边批注','翻页卡片','章节目录抽屉','知识翻转卡','摘录卡片','阅读排版面板',
 '便签书架','文稿叠放组件','灵感速记卡','写作统计尺','沉浸写作模式','段落拖动提手','自动保存指示器','历史版本时间轴',
 '可展开收藏夹','图片查看器','黑胶唱片播放器','迷你音频播放条','视频进度预览','文件预览卡','多选操作栏','可拖拽标签分类',
 '果冻加载球','骨架屏','下拉刷新','环形加载进度','空状态插画','网络异常提示','成功反馈','操作失败反馈',
 '黑白旋转球','可交互曲别针','小猫助手','墨水进度瓶','昼夜光影','活字数字','纸张抽取器','印章反馈'];
 const paths={check:'m4 12 5 5 11-11',plus:'M4 12h16M12 4v16',minus:'M4 12h16',close:'M5 5l14 14M19 5 5 19',left:'m15 5-7 7 7 7',right:'m9 5 7 7-7 7',up:'m5 15 7-7 7 7',down:'m5 9 7 7 7-7',arrow:'M3 12h18m-7-7 7 7-7 7',back:'M21 12H3m7-7-7 7 7 7',play:'M7 5q0-2 2-1l11 7q1 1 0 2L9 20q-2 1-2-1Z',pause:'M8 5v14m8-14v14',search:'M17.5 10a7.5 7.5 0 1 1-15 0 7.5 7.5 0 1 1 15 0Zm-2 5.5 5.5 5.5',heart:'M12 21C8 18 2 14 2 8c0-5 6-7 10-2 4-5 10-3 10 2 0 6-6 10-10 13Z',bookmark:'M5 7q0-4 4-4h6q4 0 4 4v13q0 2-2 1l-5-3-5 3q-2 1-2-1Z',book:'M12 6Q8 3 2 5v14q6-2 10 1 4-3 10-1V5q-6-2-10 1v14',pen:'M4 15 16 3q2-2 5 1 2 2 0 4L9 20l-6 1ZM14 5l5 5',star:'m12 2 3 6.5 7 1-5 5 1 7-6-3.4-6 3.4 1-7-5-5 7-1Z',more:'M4 12h.6m7 0h.6m7 0h.6',menu:'M3 5h18M3 12h13M3 19h16',folder:'M2 7q0-3 3-3h4l3 3h7q3 0 3 3v7q0 3-3 3H5q-3 0-3-3Z',file:'M4 6q0-4 4-4h6l6 6v10q0 4-4 4H8q-4 0-4-4ZM14 2v6h6M8 13h8m-8 4h5',copy:'M7 8h11q3 0 3 3v7q0 3-3 3h-8q-3 0-3-3ZM3 15V6q0-3 3-3h9',trash:'M3 6h18m-16 0 1 13q0 2 3 2h6q3 0 3-2l1-13M9 6V3h6v3m-5 4v7m4-7v7',share:'M12 15V2m-5 5 5-5 5 5M6 10H4v10h16V10h-2',clock:'M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0ZM12 6v6l4 2',filter:'M3 7h5m5 0h8M3 17h9m5 0h4M8 7a2.5 2.5 0 1 0 5 0 2.5 2.5 0 1 0-5 0M12 17a2.5 2.5 0 1 0 5 0 2.5 2.5 0 1 0-5 0',refresh:'M20 10A8.5 8.5 0 1 0 19 17M20 4v6h-6',expand:'M4 10V4h6m4 0h6v6M4 14v6h6m4 0h6v-6',volume:'M3 9h4l5-5v16l-5-5H3zm13-1q4 4 0 8m3-11q6 7 0 14',mic:'M8 6a4 4 0 0 1 8 0v5a4 4 0 0 1-8 0ZM5 11a7 7 0 0 0 14 0m-7 7v4m-4 0h8',image:'M7 3h10q4 0 4 4v10q0 4-4 4H7q-4 0-4-4V7q0-4 4-4Zm-4 13 5-5 6 6 3-3 4 4M15 8a1 1 0 1 0 2 0 1 1 0 1 0-2 0',sun:'M17 12a5 5 0 1 1-10 0 5 5 0 0 1 10 0ZM12 1v2m0 18v2M1 12h2m18 0h2M4 4l2 2m12 12 2 2M4 20l2-2M18 6l2-2',moon:'M21 15A10 10 0 0 1 9 3a9 9 0 0 0 12 12Z',download:'M12 3v13m-5-5 5 5 5-5M4 16v5h16v-5',calendar:'M3 9h18M7 2v5m10-5v5M3 8q0-3 3-3h12q3 0 3 3v10q0 3-3 3H6q-3 0-3-3ZM8 13h2m4 0h2m-8 4h2',home:'M3 11 12 3l9 8v7q0 3-3 3H6q-3 0-3-3ZM9 16q3 2 6 0',link:'M9 14l6-6m-5 1 4-4a4 4 0 0 1 6 6l-3 3m-3 1-4 4a4 4 0 0 1-6-6l3-3',grip:'M8 5v.3m0 6v.3m0 6v.3m8-13v.3m0 6v.3m0 6v.3',message:'M3 8q0-5 5-5h8q5 0 5 5v5q0 5-5 5h-5l-6 4v-5q-2-1-2-4ZM8 10h8',feather:'M3 21 17 7M6 18l1-8 6-6q4-4 7 0t-1 8l-2 2h-4v3Z',tune:'M3 7h18M3 17h18M8 4v6m8 4v6'};
 paths.settings=paths.filter;
 function icon(name,size=20){return `<svg class="lab-icon" width="${size}" height="${size}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="${['more','grip'].includes(name)?3:1.75}" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="${paths[name]||paths.star}"/></svg>`}
 function register(id,hint,init){if(!titles[id-1]||catalog.has(id))throw Error('控件编号无效 '+id);catalog.set(id,{id,hint,init})}
 function dispose(el){running.get(el)?.();running.delete(el)}
 const roll=window.MeanRoll;
 // Optical pressure is local. Pointer ownership stays with the control, including pinch gestures.
 function contact(el,api){
  let point=null,button=null;
  const spring=MeanControlEngine.pressure(level=>{
    el.style.setProperty('--touch-level',Math.min(1,Math.abs(level)).toFixed(3));
    el.style.setProperty('--touch-radius',(29+17*level).toFixed(2)+'px');
    if(button)button.style.setProperty('--gel-scale',`${1-.032*level} ${1-.078*level}`);
  },()=>{
    button?.style.removeProperty('--gel-scale');button=null;
    for(const v of ['--touch-x','--touch-y','--touch-level','--touch-radius'])el.style.removeProperty(v);
  });
  function clear(){point=null;spring.stop()}
  function follow(e){if(point?.id!==e.pointerId)return;el.style.setProperty('--touch-x',(e.clientX-point.x)+'px');el.style.setProperty('--touch-y',(e.clientY-point.y)+'px')}
  function release(e){if(point?.id===e.pointerId){point=null;spring.up()}}
  api.on(el,'pointerdown',e=>{
   if(api.reduced||e.button!==0||!e.isPrimary||e.target.closest('[data-mean-press],[data-mean-control],button[data-tactile],.mean-curve,.mean-search-field'))return;
   button?.style.removeProperty('--gel-scale');
   button=e.target.closest('button:not(:disabled),a[href]');
   // A draggable surface controls its own geometry. Do not move the contact coordinate system.
   if(button&&(button.matches('.mc-press,.ml-drag,.rd-moon,.sig-globe,.sig-seal,[role=slider],[role=switch]')||['none','pan-y','pan-x'].includes(getComputedStyle(button).touchAction)))button=null;
   const r=el.getBoundingClientRect();point={id:e.pointerId,x:r.left,y:r.top};
   spring.down();follow(e);
  },{capture:true,passive:true});
  api.on(window,'pointermove',follow,{capture:true,passive:true});api.on(window,'pointerup',release,true);
  api.on(window,'pointercancel',release,true);api.on(window,'blur',clear);api.cleanup(clear);
 }
 function mount(el,id){
  dispose(el);el.replaceChildren();el.dataset.id=id;
  const ctrl=new AbortController(),callbacks=[],timers=new Set(),loops=new Set(),spec=catalog.get(id);
  const api={signal:ctrl.signal,get reduced(){return style.quiet},get speed(){return style.state.speed},ms:t=>style.quiet?0:t/style.state.speed,
   get elasticity(){return style.state.elastic/100},get damping(){return style.state.damping/100},
   on(obj,type,fn,options={}){const opt=typeof options==='boolean'?{capture:options}:options;obj.addEventListener(type,fn,{...opt,signal:ctrl.signal});return fn},
   timeout(fn,ms){const n=setTimeout(()=>{timers.delete(n);fn()},ms);timers.add(n);return n},
   interval(fn,ms){const n=setInterval(fn,Math.max(16,ms));loops.add(n);return n},
   cleanup(fn){callbacks.push(fn)},icon,roll,
   animate(node,frames,options={}){const opts=typeof options==='number'?{duration:options}:{...options};if(style.quiet)Object.assign(opts,{duration:0,delay:0,iterations:1});const a=node.animate(frames,opts);a.playbackRate=style.state.speed;return a},
   toast:text=>toast(text)
  };
  running.set(el,()=>{ctrl.abort();timers.forEach(clearTimeout);loops.forEach(clearInterval);for(const f of callbacks)try{f()}catch(e){console.error(e)}el.querySelectorAll('video,audio').forEach(n=>n.pause());el.getAnimations({subtree:true}).forEach(a=>a.cancel())});
  if(!spec){el.textContent='控件尚未载入';return}
  contact(el,api);const cleanup=spec.init(el,api);if(typeof cleanup==='function')callbacks.push(cleanup);
 }
 let timeout;
 function toast(text){
  const t=document.querySelector('#labToast')||document.createElement('div');
  t.id='labToast';t.setAttribute('role','status');
  (document.querySelector('#focusLab[open]')||document.body).append(t);
  clearTimeout(timeout);if(t.hidden)t.textContent=text;else roll(t,text);t.hidden=false;
  if(!style.quiet)t.animate([{opacity:0,translate:'-50% 8px',scale:'.95 .82'},{opacity:1,translate:'-50% 0',scale:'1'}],{duration:240/style.state.speed,easing:'ease-out'});
  timeout=setTimeout(()=>t.hidden=true,1800);
 }
 function exit(node,done){
  if(style.quiet)return done();
  const s=getComputedStyle(node),from={opacity:s.opacity,transform:s.transform};
  node.getAnimations().forEach(a=>a.cancel());
  const a=node.animate([from,{opacity:0,transform:'translateY(9px) scale(.96,.91)'}],{duration:195/style.state.speed,easing:'cubic-bezier(.46,0,.7,.9)'});
  a.onfinish=done;
 }
 return {groups,symbols,titles,icon,register,catalog,dispose,mount,toast,roll,exit};
})();
