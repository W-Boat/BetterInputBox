(() => {
  'use strict';
  const {el,group,hint,btn,field,call,toggle,segment,row,back,go,refresh,toast,confirm,run,actions}=B;
  function finish(root){if(root.isCurrent())back();}
  B.appearance=()=>{
    LabStyle.save();
    run(()=>call('tone',{dark:document.documentElement.dataset.tone==='dark'}));
  };
  const style=LabStyle.state;
  matchMedia('(prefers-color-scheme:dark)').addEventListener('change',()=>B.appearance());
  function apply(){
    localStorage.setItem('mean.prefs.v1',JSON.stringify({tone:style.tone,reduce:style.reduce}));
    MeanMaterial.save(style); Object.assign(MeanMaterial.state,MeanMaterial.read());B.appearance();
  }
  B.page('settings','设置',root=>{
    const open=(name,label)=>Object.assign(row(label,'',null,()=>go(name)),{id:name});
    const tones=['auto','light','dark'];
    const tone=segment('外观',['跟随系统','浅色','深色'],tones.indexOf(style.tone),i=>{style.tone=tones[i];apply();});
    const hour=B.select('新的一天开始于',B.state.hour,Array.from({length:24},(_,i)=>[i,`${String(i).padStart(2,'0')}:00`]),async next=>{
      try { await call('hour',{hour:Number(next)});await refresh(); }
      finally { hour.input.value=B.state.hour; }
    });
    const motion=toggle('减少动态效果',style.reduce,value=>{style.reduce=value;apply();});
    const range=el('div','speed');
    const speed=el('span','caption');
    function label(v){speed.textContent=`动效速度　${Number(v.toFixed(1))} 倍`;}
    label(style.speed);
    MeanControls.mount(range,'006',{label:'动效速度',value:style.speed,min:.5,max:1.5,step:.1,onPreview:label,onCancel:()=>label(style.speed),onCommit:v=>{style.speed=v;label(v);apply();}});
    root.append(group('',open('words','简写与计次'),open('alerts','通知与提醒'),open('models','模型服务'),open('calendar','系统日历'),hour),
      group('外观',tone,motion,el('div','',speed,range)),hint('记录与附件只保存在本机。私密记录会隐藏预览，卸载前请留存重要内容。'));
  });
  B.page('edit','新建事项',(root,params)=>{
    const task=B.state.todos.find(v=>v.id===params.id);
    if(params.id&&!task)return root.append(hint('事项已删除'));
    if(task)root.setTitle('编辑事项');
    const original=task||params;
    const title=field('事项',original.title||'',{maxLength:500,placeholder:'想做什么？'});
    title.input.id='task-title';
    let must=!!original.must, due=original.due || null;
    const flag=segment('语气',['想做','别忘'],Number(must),i=>must=!!i);
    const pick=el('div','due-pick'), status=el('div');
    const init=new Date(due || Math.ceil((Date.now()+1800000)/300000)*300000);
    const date=field('提醒日期',B.day(init),{type:'date'}),clock=field('时间',B.time(init),{type:'time'});
    const ruler=el('div','ruler');ruler.dataset.minutes=init.getHours()*60+init.getMinutes();Lab.mount(ruler,33);
    root.signal.addEventListener('abort',()=>Lab.dispose(ruler));
    const getTime=()=>new Date(`${date.input.value}T${clock.input.value}`).getTime();
    ruler.onMinutes=m=>{clock.input.value=String(Math.floor(m/60)).padStart(2,'0')+':'+String(m%60).padStart(2,'0');due=getTime();};
    clock.input.onchange=()=>{due=getTime();if(Number.isFinite(due)){const d=new Date(due);ruler.setMinutes(d.getHours()*60+d.getMinutes());}};
    date.input.onchange=()=>{due=getTime();};
    pick.append(el('div','time-fields',date,clock),ruler,status);
    async function availability(){
      if(!due)return;
      const s=await call('alerts.status');
      status.replaceChildren();
      if(!s.permission||!s.enabled||s.dueBlocked||!s.reminders)status.append(row('提醒尚未开启','保存后可能收不到通知',btn('通知设置',()=>go('alerts'),'settings','icon')));
      else if(!s.exact)status.append(row('系统可能延迟提醒','',btn('精确提醒',()=>go('alerts'),'clock','icon')));
    }
    const remind=toggle('到时提醒',!!due,v=>{
      due=v?getTime():null;pick.hidden=!v;
      if(v){B.animate(pick,[{opacity:0,transform:'translateY(-9px)'},{opacity:1,transform:'none'}]);return availability();}
    });
    pick.hidden=!due;root.onResume=availability;run(availability);
    let saving=false;
    const save=btn('保存事项',async()=>{
      if(saving)return;
      if(!title.input.value.trim()){title.input.focus();return toast('请填写事项');}
      if(!pick.hidden&&(!Number.isFinite(due)||due<=Date.now()&&due!==original.due))return toast('请选择未来的提醒时间');
      saving=true;
      try{
        await call('saveTodo',{id:task?.id??null,source:original.source??null,word:original.word??null,due,title:title.input.value.trim(),must});
        await refresh();finish(root);B.haptic();
        if(params.onSave)params.onSave();
        if(due)toast(`提醒已设在 ${B.day(new Date(due))} ${B.time(due)}`);
      }finally{saving=false;}
    },'check','icon');save.id='save-task';root.actions(save);
    root.append(group('',title,flag,remind,pick));
    if(task?.word)root.append(row('来自简写',task.word,null,()=>go('words',{token:task.word})));
    if(original.source)root.append(row('查看原记录','',null,()=>go('detail',{id:original.source})));
    const schedule=btn('另存到日历',()=>go('calendar',{title:title.input.value.trim(),start:due||undefined}),'calendar');
    const remove=task?btn('删除事项',async()=>{
      if(!saving&&await confirm('删除这件事？','简写和原记录会保留。','删除',true)){
        await call('deleteTask',{id:task.id});await refresh();finish(root);
      }
    },'trash','danger'):null;
    root.append(actions(schedule,remove));
    if(task?.day<B.state.today&&!task.done&&!task.archived){
      const move=async forward=>{await call('carry',{id:task.id,forward});await refresh();finish(root);};
      root.append(B.pair(btn('放下',()=>move(false)),btn('带到今天',()=>move(true))));
    }
    root.onBack=()=>{
      if(saving)return true;
      if(title.input.value===(original.title||'')&&must===!!original.must&&due===(original.due||null))return false;
      run(async()=>{if(await confirm('放弃修改？','事项还没有保存。','放弃',true))finish(root);});return true;
    };
  });
  B.page('meanings','这些词以后这样记吗？',(root,{tokens}={})=>{
    const pending=B.state.pending.filter(p=>!tokens||tokens.includes(p.token));
    if(!pending.length)return finish(root);
    const list=el('div','meanings'), values=new Map(), timers=new Map();
    let committing=false;
    function write(item){return call('draft',{token:item.token,title:item.input.value,onlyCount:item.onlyCount});}
    function changed(item){
      item.touched=true;clearTimeout(timers.get(item.token));
      timers.set(item.token,setTimeout(()=>run(()=>write(item)),280));
    }
    for(const p of pending){
      const text=field(p.token+(p.amount>1?` × ${p.amount}`:''),p.draft,{placeholder:'填写事项',maxLength:120});
      const item={...p,input:text.input};values.set(item.token,item);
      item.input.disabled=item.onlyCount;
      item.input.oninput=()=>changed(item);
      const only=el('div','count');
      MeanControls.mount(only,'004',{text:'只计次',label:`${p.token}只计次`,value:p.onlyCount,onCommit:v=>{
        item.onlyCount=v;item.input.disabled=v;changed(item);
      }});
      const keep=btn(`把${p.token}保留为原文`,async()=>{
        if(committing)return;
        clearTimeout(timers.get(p.token));await call('keep',{token:p.token});values.delete(p.token);line.remove();await refresh();if(!values.size)finish(root);
      },'file','icon');
      const line=el('div','word-line',text,only,keep);list.append(line);
    }
    async function later(){
      if(committing)return;committing=true;
      try{timers.forEach(clearTimeout);await Promise.all([...values.values()].map(write));await refresh();finish(root);}
      finally{committing=false;}
    }
    root.signal.addEventListener('abort',()=>timers.forEach(clearTimeout));
    root.onBack=()=>{run(later);return true;};
    const resolve=btn('确认并记住',async()=>{
      if(committing)return;
      const rows=[...values.values()];
      const missing=rows.find(i=>!i.input.value.trim()&&!i.onlyCount);
      if(missing){missing.input.focus();return toast(`填一下「${missing.token}」的意思，或选只计次`);}
      committing=true;timers.forEach(clearTimeout);
      try{
        await call('resolve',{values:rows.map(i=>({token:i.token,title:i.input.value.trim(),onlyCount:i.onlyCount}))});
        await refresh();B.haptic();finish(root);
      }finally{committing=false;}
    },'check','primary');resolve.id='resolve';
    root.append(list,B.pair(btn('稍后',later),resolve),actions(btn('模型设置',()=>go('models'),'','bare')));
    const toSuggest=pending.filter(p=>!p.draft&&!p.onlyCount).map(p=>p.token);
    if(toSuggest.length)run(async()=>{
      const suggestions=await B.suggest(toSuggest);
      if(root.signal.aborted||committing)return;
      for(const [token,title] of Object.entries(suggestions)){
        const item=values.get(token);if(!item||item.touched||item.input.value||item.onlyCount)continue;
        item.input.value=title;changed(item);
      }
    });
  });
  B.page('words','简写与计次',(root,params)=>{
    let q=params.token||'';
    const results=el('div'),filter=B.search('搜简写或意思',q,value=>{q=value.trim();render();});
    root.append(filter,results);
    function edit(w){
      let onlyCount=w.title==null;
      const text=field('对应事项',w.title||'',{maxLength:120});text.input.disabled=onlyCount;
      const count=toggle('只计次',onlyCount,v=>{onlyCount=v;text.input.disabled=v;});
      const save=btn('保存',async()=>{
        if(!onlyCount&&!text.input.value.trim())return text.input.focus();
        await call('changeWord',{token:w.token,title:text.input.value,onlyCount});d.close();await refresh();
      },'check','primary');
      const remove=btn('忘记',async()=>{await call('changeWord',{token:w.token,forget:true});d.close();await refresh();},'trash','danger');
      const d=B.dialog(w.token,[text,count,hint('改动只影响以后的输入。忘记后累计次数也会清除。'),B.pair(remove,save)]);
    }
    function render(){
      const rows=B.state.words.filter(w=>(w.token+' '+(w.title||'')).includes(q));
      results.replaceChildren();
      if(B.state.pending.length)results.append(row('待确认的简写',B.state.pending.map(p=>p.token).join('、'),null,()=>go('meanings')));
      results.append(...rows.map(w=>row(w.token,'',el('span',w.title?'':'tally',w.title??`${w.count} 次`),()=>edit(w))));
      if(!results.childElementCount)results.append(hint(q?'没有匹配的简写':'下次输入一两个字时，可以把它记成事项，或只计次。'));
    }
    root.onUpdate=root.onResume=render;render();
  });
})();
