(() => {
  'use strict';
  const {el,btn,press,group,hint,row,field,call,toast,refresh,go,back,animate,run,actions}=B;
  const id=(name,node)=>Object.assign(node,{id:name});
  const tool=(name,label,icon,fn=()=>go(name))=>id(name,btn(label,fn,icon,'icon'));
  const parse=date=>new Date(date+'T12:00:00');
  const weather=['晴','多云','阴','小雨','大雨','雪','雾'];
  const skyText=sky=>{
    if(!sky?.morning&&!sky?.evening)return '今天心情如何？';
    if(sky.morning&&sky.evening&&sky.morning!==sky.evening)return `早上${sky.morning}，晚上${sky.evening}。`;
    return `今天${sky.evening||sky.morning}。`;
  };
  const appear=(n,i=0)=>animate(n,[{opacity:0,transform:'translateY(15px)'},{opacity:1,transform:'none'}],385,undefined,i*49);
  const busyTasks=new Set();
  function taskButton(item){
    const edit=()=>go('edit',{id:item.id});
    const button=btn(item.title,async e=>{
      if(long || busyTasks.has(item.id))return;
      const now=B.state.todos.find(v=>v.id===item.id);if(!now)return;
      busyTasks.add(item.id);B.haptic();
      const next=!now.done;
      button.setAttribute('aria-checked',String(next));
      try{await call('done',{id:item.id,done:next});await refresh();}
      catch(e){button.setAttribute('aria-checked',String(!next));throw e;}
      finally{busyTasks.delete(item.id);}
    },'','bare');
    button.className='task';button.dataset.key=item.id;
    button.setAttribute('role','checkbox');button.setAttribute('aria-checked',String(item.done));
    if(item.due)button.title=`${B.time(item.due)} 提醒`;
    let timer,x,y,long=false;
    const clear=()=>clearTimeout(timer);
    button.onpointerdown=e=>{
      if(e.button!==0||!e.isPrimary)return;
      clear();long=false;x=e.clientX;y=e.clientY;
      timer=setTimeout(()=>{if(button.closest('.page.active')){long=true;B.haptic();edit();}},520);
    };
    button.onpointermove=e=>{if(Math.hypot(e.clientX-x,e.clientY-y)>10)clear();};
    button.onpointerup=button.onpointercancel=button.onpointerleave=clear;
    button.oncontextmenu=e=>e.preventDefault();
    button.onkeydown=e=>{if(e.key==='F2'||e.key==='ContextMenu'){e.preventDefault();edit();}else long=false;};
    return button;
  }
  function sentence(host,tasks,oldDay=false){
    const key=JSON.stringify(tasks.map(t=>[t.id,t.title,t.must,t.due]));
    if(host.plan===key){
      const done=new Map(tasks.map(t=>[String(t.id),t.done]));
      host.querySelectorAll('.task').forEach(b=>b.setAttribute('aria-checked',String(done.get(b.dataset.key))));return;
    }
    host.plan=key;host.hidden=!tasks.length;host.replaceChildren();if(!tasks.length)return;
    const line=el('p','sentence');
    let expanded=false;
    function layout(prioritize=false){
      line.replaceChildren();line.classList.toggle('clamped',!expanded);
      let any=false;
      const ordered=prioritize?[tasks.filter(t=>!t.done),tasks.filter(t=>t.done)]:[tasks];
      for(const batch of ordered){
        for(const must of [false,true]){
          const entries=batch.filter(t=>t.must===must);if(!entries.length)continue;
          if(any)line.append('，');
          line.append(must?'别忘了':oldDay?'那天想':'今天想');
          entries.forEach((item,i)=>{if(i)line.append('、');line.append(taskButton(item));});
          any=true;
        }
      }
      line.append('。');
    }
    layout();host.append(line);
    const more=btn('展开',()=>{
      expanded=!expanded;
      const h=line.clientHeight;line.classList.toggle('clamped',!expanded);more.textContent=expanded?'收起':'展开';more.setAttribute('aria-expanded',String(expanded));
      animate(line,[{height:h+'px'},{height:line.clientHeight+'px'}]);
    },'','bare');more.classList.add('fold-line');more.hidden=true;host.append(more);
    let prioritized=false;
    function measure(){
      if(expanded||!line.isConnected)return;
      more.hidden=line.scrollHeight<=line.clientHeight+2;
      if(!more.hidden&&!prioritized&&tasks.some(t=>t.done)){prioritized=true;layout(true);}
    }
    requestAnimationFrame(measure);document.fonts.ready.then(measure);
    const observer=new ResizeObserver(measure);observer.observe(line);
    host.release?.();host.release=()=>observer.disconnect();
    appear(line);
  }
  function records(host,entries){
    const previous=new Map([...host.children].map(n=>[n.key,n]));
    const rows=entries.map(e=>{
      const key=JSON.stringify(e);const before=previous.get(key);if(before)return before;
      const title=e.hidden?(e.expires?'临时私密记录':'私密记录'):e.text.trim()||e.files[0]?.name||'附件';
      const detail=e.hidden?'':[e.tag,e.files.length?`${e.files.length} 个附件`:'',e.parent?'后续':''].filter(Boolean).join(' · ');
      const body=el('span','item-main',el('span','excerpt',title),detail?hint(detail):null);
      const line=press(el('button','note-line',el('time','',B.time(e.time)),body),()=>go('detail',{id:e.id}));
      line.key=key;
      const index=e.files.findIndex(f=>f.mime.startsWith('image/'));
      if(index>=0&&!e.hidden){
        const img=el('img','thumb');img.alt='';line.append(img);
        const observer=new IntersectionObserver(changes=>{
          if(changes.some(c=>c.isIntersecting)){
            observer.disconnect();call('thumb',{id:e.id,index}).then(url=>{if(line.isConnected)img.src=url;},()=>img.remove());
          }
        });observer.observe(img);line.dispose=()=>observer.disconnect();
      }
      return line;
    });
    const keep=new Set(rows);
    for(const old of previous.values())if(!keep.has(old)){old.dispose?.();old.remove();}
    rows.forEach((n,i)=>{if(n!==host.children[i]){host.insertBefore(n,host.children[i]||null);appear(n,Math.min(i,4));}});
  }
  function carryArea(host,date){
    const tasks=B.state.todos.filter(t=>t.day<date&&!t.archived&&!t.done);
    host.replaceChildren();host.hidden=!tasks.length;
    if(!tasks.length)return;
    const open=btn(`之前还有 ${tasks.length} 件事`,()=>{
      const list=group('');
      const d=B.dialog('之前的事',list,{sheet:true});
      const render=()=>{
        list.replaceChildren();
        const pending=B.state.todos.filter(t=>t.day<date&&!t.archived&&!t.done);
        if(!pending.length){d.close();return;}
        for(const t of pending){
          const apply=async action=>{
            if(action==='done')await call('done',{id:t.id,done:true});else await call('carry',{id:t.id,forward:action==='move'});
            await refresh();render();
          };
          list.append(row(t.title,t.day),actions(btn('带到今天',()=>apply('move')),btn('补勾',()=>apply('done'),'check','bare'),btn('放下',()=>apply('leave'),'','bare')));
        }
      };render();
    },'','bare');host.append(open);
  }
  function catMode(cat,n){if(cat.firstChild?.dataset.mode!==String(n))cat.querySelectorAll('.sig-dual button')[n]?.click();}
  function setupComposer(root,cat){
    const box=el('footer','writer'), inputArea=el('div','note-box'), tray=el('div','tray');
    Lab.mount(inputArea,28);const slip=inputArea.querySelector('.mi-slip');
    const input=id('composer',slip.querySelector('textarea'));
    const send=tool('send','发送','arrow',submit), more=tool('more','更多','plus',options);
    input.placeholder='写点什么…';input.autocomplete='off';
    slip.replaceChildren(more,input,send);box.append(tray,inputArea);root.parentNode.append(box);
    let op=crypto.randomUUID(), files=[],plain=false,parent=null,hidden=false,temporary=false,lock=false,queue=[],timer,guarded=false;
    const occupied=()=>!!(input.value||files.length||parent!=null||lock);
    const state=()=>({text:input.value,files,op,parent,plain,privateEntry:hidden,temporary});
    const memo=()=>{clearTimeout(timer);timer=setTimeout(()=>run(()=>call('draftInput',state())),220);};
    function draw(){
      if(hidden!==guarded){guarded=hidden;B.guard(guarded);}
      tray.replaceChildren();
      const chip=(name,fn)=>{const b=btn(name,()=>{if(!lock){fn();draw();}},'close','bare');tray.append(b);};
      if(parent!=null)chip('追加记录',()=>{parent=null;plain=false;});
      if(hidden)chip(temporary?'30 分钟后清除':'私密',()=>{hidden=false;temporary=false;});
      else if(plain&&parent==null)chip('原文保存',()=>plain=false);
      files.forEach(f=>chip(f.name,()=>{files=files.filter(x=>x.id!==f.id);run(()=>call('unpick',{id:f.id}));}));
      if(queue.length)tray.append(btn(`${queue.length} 条分享待接收`,()=>{if(!occupied())acceptNext();else toast('先保存当前内容，即可接收下一条分享');},'share','bare'));
      send.disabled=lock||!(input.value.trim()||files.length);more.disabled=lock;
      input.readOnly=lock;inputArea.resizeNote();memo();
    }
    function restore(p){
      op=p.op||crypto.randomUUID();files=p.files||[];input.value=p.text||'';plain=!!p.plain;parent=p.parent??null;hidden=!!p.privateEntry;temporary=!!p.temporary;draw();
    }
    function acceptNext(){if(!queue.length||occupied()||!root.isCurrent())return;restore(queue.shift());}
    B.compose=values=>{
      if(occupied()){toast('输入框里还有草稿，请先保存');return false;}
      B.home();restore(values);input.focus();return true;
    };
    let fetching=false;
    B.incoming=async()=>{
      if(fetching)return;fetching=true;
      try{let shared;do{
        shared=await call('share');if(!shared)break;
        queue.push({...shared,plain:true});
        if(shared.excess)toast('每次最多接收 32 个文件，请分批分享');
      }while(shared.more);
      if(queue.length){acceptNext();draw();if(!root.isCurrent())toast('已接收分享，回到今天可以查看');}
      }finally{fetching=false;}
    };
    function options(){
      const choices=el('div','shortcuts');
      const d=B.dialog('',choices,{sheet:true});
      function action(label,glyph,fn){choices.append(btn(label,async()=>{d.close();await fn();},glyph,'bare'));}
      async function pick(images){
        const added=await call('pick',{images});
        if(added.length){files.push(...added);temporary=false;draw();}
      }
      action('图片','image',()=>pick(true));action('文件','folder',()=>pick(false));
      action('事项','check',()=>go('edit',{title:hidden?'':input.value.slice(0,500),onSave:()=>{if(!hidden&&input.value.length<=500&&!files.length)restore({});}}));
      action('日程','calendar',()=>go('calendar',{title:hidden?'':input.value.slice(0,160)}));
      const lines=group('',B.toggle('仅保留原文',plain,v=>{plain=v;draw();}),B.toggle('私密保存',hidden,v=>{hidden=v;temporary=false;draw();}));
      if(!files.length)lines.append(row('临时保存 30 分钟','到期后自动清除文字',null,()=>{hidden=true;temporary=true;draw();d.close();}));
      choices.after(lines);
    }
    async function sensitive(){
      return new Promise(resolve=>{
        const choose=mode=>{resolve(mode);d.close();};
        const content=group('',hint('内容可能含有凭证。私密记录会隐藏预览，不发给模型。'),
          files.length?null:btn('只留 30 分钟',()=>choose('temp'),'clock'),btn('私密保存',()=>choose('private'),'','primary'),btn('返回修改',()=>choose(null),'','bare'));
        const d=B.dialog('确认保存方式',content,{onCancel:()=>resolve(null)});
      });
    }
    async function submit(){
      if(lock||send.disabled)return;
      lock=true;input.blur();draw();catMode(cat,2);
      const payload={...state(),files:files.map(f=>f.id)};
      try{
        let result=await call('capture',payload);
        if(result.sensitive){
          const mode=await sensitive();if(!mode)return;
          result=await call('capture',{...payload,privateEntry:true,temporary:mode==='temp'});
        }
        B.haptic();restore({});await refresh();
        if(result.ask?.length&&root.isCurrent())await go('meanings',{tokens:result.ask});
        else if(result.reused){
          const old=B.state.todos.find(v=>v.id===result.reused);
          if(old)toast('已保留未完成的事项','另建一件',async()=>{await call('saveTodo',{title:old.title,must:old.must,word:old.word});await refresh();});
        }else if(result.counted)toast(`已记 ${result.counted} 次`);
        else if(result.original){requestAnimationFrame(()=>root.scrollTo({top:root.scrollHeight,behavior:LabStyle.quiet?'instant':'smooth'}));}
        else if(B.state.pending.length)toast('这条简写还没确认','查看',()=>go('meanings'));
      }finally{lock=false;catMode(cat,0);acceptNext();draw();}
    }
    input.onfocus=()=>catMode(cat,1);
    input.onblur=()=>catMode(cat,0);
    input.oninput=()=>{op=crypto.randomUUID();draw();};
    input.onkeydown=e=>{if(!e.isComposing&&e.key==='Enter'&&(e.metaKey||e.ctrlKey)){e.preventDefault();send.click();}};
    window.addEventListener('resize',()=>requestAnimationFrame(()=>inputArea.resizeNote()));
    const init=async()=>{const draft=await call('resumeInput');if(draft&&!occupied())restore(draft);draw();await B.incoming();};
    return {init,acceptNext};
  }
  B.page('home','今天',async root=>{
    const top=el('header','home-header',id('history',btn('以前',()=>go('history'),'book','bare')),
      el('div','tools gel',tool('search','查找','search'),tool('calendar','日历','calendar'),tool('settings','设置','settings')));
    root.before(top);
    const date=el('span','date-no'),month=el('span','month'),week=el('span','weekday');
    const dateTitle=press(el('button','date-title',date,el('span','date-side',month,week)),()=>go('history'));
    dateTitle.setAttribute('aria-label','查看以前的记录');
    const sky=id('sky',btn('记录心情',()=>go('sky'),'sun','bare'));
    const cat=el('div','cat');Lab.mount(cat,75);
    const hero=el('div','hero',el('div','date-block',dateTitle,sky),cat);
    const tasks=el('div','tasks'),carry=el('div','carry'),pending=el('div','pending'),feed=el('div','notes'),last=el('p','closing');
    const empty=el('div','quiet-day',el('p','','今天，想做些什么？'),btn('试试简写',()=>{
      const example='快递 电话 洗';const input=document.querySelector('#composer');
      if(input.value)return input.focus();input.value=example;input.dispatchEvent(new Event('input'));input.focus();input.select();
    },'pen','bare'));
    root.append(hero,tasks,pending,carry,empty,feed,last);
    const writer=setupComposer(root,cat);
    function render(){
      const s=B.state,d=parse(s.today),skyState=s.skies[s.today];
      const items=s.todos.filter(t=>t.day===s.today&&!t.archived),entries=s.entries.filter(e=>e.day===s.today);
      MeanRoll(date,String(d.getDate()).padStart(2,'0'));month.textContent=`${d.getMonth()+1} 月`;week.textContent=`星期${'日一二三四五六'[d.getDay()]}`;
      const sum=skyText(skyState),mood=skyState?.evening||skyState?.morning;
      sky.replaceChildren(B.icon(skyState?.evening?'moon':'sun',19),el('span','',sum));
      sky.setAttribute('aria-label',sum);sky.dataset.weather=mood||'';
      if(!items.length)tasks.release?.();sentence(tasks,items);records(feed,entries);carryArea(carry,s.today);
      pending.hidden=!s.pending.length;pending.replaceChildren();
      if(!pending.hidden)pending.append(row(`有 ${s.pending.length} 个简写待确认`,s.pending.slice(0,7).map(p=>p.token).join('、'),null,()=>go('meanings')));
      last.textContent=skyState?.last||'';last.hidden=!last.textContent;
      empty.hidden=!!(entries.length||items.length||s.pending.length||!carry.hidden||last.textContent);
      hero.classList.toggle('empty',!empty.hidden);writer.acceptNext();
    }
    root.onResume=root.onUpdate=render;render();
    appear(top);appear(hero,1);appear(empty,3);appear(root.parentNode.querySelector('.writer'),2);
    await writer.init();
  });
  B.page('sky','今天的心情',(root,{day=B.state.today})=>{
    const previous=B.state.skies[day]||{},values={morning:null,evening:null,...previous};
    if(day!==B.state.today)root.setTitle(day);
    const cat=el('div','cat sky-cat');Lab.mount(cat,75);root.append(cat);
    root.signal.addEventListener('abort',()=>Lab.dispose(cat));
    for(const [key,label] of [['morning','早上'],['evening','晚上']]){
      const options=el('div','moods');
      const highlight=()=>{for(const b of options.children)b.setAttribute('aria-pressed',String(b.dataset.weather===values[key]));};
      for(const name of weather){
        const b=btn(name,()=>{values[key]=name===values[key]?null:name;highlight();catMode(cat,key==='evening'?3:0);B.haptic();},'','bare');b.dataset.weather=name;options.append(b);
      }
      highlight();root.append(group(label,options));
    }
    const last=field('收尾一句',previous.last||'',{type:'textarea',rows:2,maxLength:300,placeholder:'今天最想留下的那句话…'});root.append(last);
    const save=btn('保存心情',async()=>{await call('sky',{day,...values,last:last.input.value});await refresh();if(root.isCurrent())back();},'check','icon');
    save.id='save-sky';root.actions(save);
    root.onBack=()=>{
      if(['morning','evening'].every(k=>values[k]===(previous[k]||null))&&last.input.value===(previous.last||''))return false;
      run(async()=>{if(await B.confirm('放弃修改？','心情和收尾还没有保存。','放弃',true)&&root.isCurrent())back();});return true;
    };
  });
  B.page('history','以前',(root,params)=>{
    let chosen=params.day||B.state.today;
    const month=btn('本月',()=>pick(B.state.today),'','bare');
    const head=el('div','mi-month-head',btn('上个月',()=>move(-1),'left','icon'),month,btn('下个月',()=>move(1),'right','icon'));
    const grid=el('div','mi-month');
    const calendar=el('div','mi mi-heat',head,grid);
    const chart=MeanDeskControls.heatmap(grid,{signal:root.signal,onSelect:pick});
    const title=el('h2'),tasks=el('div','tasks'),notes=el('div','notes'),last=el('p','closing'),summary=el('p','hint');
    const body=el('div','past',el('div','past-head',title,btn('补写回顾',reflect,'pen','icon')),summary,tasks,notes,last);
    root.append(calendar,body);
    root.actions(btn('日历',()=>go('calendar',{day:chosen}),'calendar','icon'));
    function pick(key){const prior=chosen;chosen=key;render();if(prior!==chosen)appear(body);}
    function move(by){const d=parse(chosen);d.setDate(1);d.setMonth(d.getMonth()+by);pick(B.day(d));}
    function reflect(){
      const text=field('补写回顾','',{type:'textarea',rows:4,maxLength:300000});
      const d=B.dialog(chosen,[text,hint('以私密记录追加，保留写下回顾的日期。'),B.pair(btn('取消',()=>d.close()),btn('保存',async()=>{
        await call('reflection',{day:chosen,text:text.input.value});d.close();await refresh();
      },'check'))]);text.input.focus();
    }
    function render(){
      const s=B.state,d=parse(chosen),y=d.getFullYear(),m=d.getMonth();
      const counts=new Map();for(const item of [...s.entries,...s.todos,...Object.keys(s.skies).map(day=>({day}))])counts.set(item.day,(counts.get(item.day)||0)+1);
      const days=Array.from({length:new Date(y,m+1,0).getDate()},(_,i)=>{
        const date=new Date(y,m,i+1,12),key=B.day(date),count=counts.get(key)||0;
        return {d:date,key,level:Math.min(4,count),title:`${key}，${count} 条`};
      });chart.update(days,{today:s.today,selected:chosen,cursor:chosen});
      MeanRoll(month,`${y} 年 ${m+1} 月`);MeanRoll(title,`${m+1} 月 ${d.getDate()} 日`);
      const sky=s.skies[chosen],items=s.todos.filter(t=>t.day===chosen),entries=s.entries.filter(e=>e.day===chosen);
      summary.textContent=sky?.morning||sky?.evening?skyText(sky).replace('今天','这天'):!entries.length&&!items.length&&!sky?.last?'这一天还没有记录。':'';
      sentence(tasks,items,chosen!==s.today);records(notes,entries);last.textContent=sky?.last||'';last.hidden=!last.textContent;
    }
    root.signal.addEventListener('abort',()=>{tasks.release?.();for(const n of notes.children)n.dispose?.();});
    root.onUpdate=root.onResume=render;render();
  });
  B.open();
})();
