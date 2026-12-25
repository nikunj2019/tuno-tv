/* Indi TV • LG webOS TV client. No catalog or test credentials ship here. */
(function () {
  'use strict';
  const screen=document.getElementById('screen'), notice=document.getElementById('notice');
  const names={home:'Home',itv:'Live TV',vod:'Movies',series:'Series',guide:'Guide',search:'Search',saved:'My list',mix:'Sports Mix',settings:'Settings'};
  const kinds=['itv','vod','series'];
  let groups,cache,account,draft,portal,history,saved,hidden,positions,queue=[];
  let state,stack=[],attempt=0,loading=false,zones,nowPlaying=0,renderTimer,noticeTimer,exitTime=0;
  const logo='<div class="brand"><svg viewBox="0 0 42 56" aria-hidden="true"><circle cx="8" cy="7" r="5.6" fill="#ffab48"/><path d="M3 19 Q3 13 9 16 L38 32 Q43 35 38 38 L9 54 Q3 57 3 51 Z" fill="#70f8d3"/></svg>Indi TV</div>';
  const esc=v=>String(v==null?'':v).replace(/[&<>"']/g,x=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[x]));
  const key=t=>t.type+'.'+t.id;
  const seriesGroup=g=>/\b(SERIES|TV SHOWS?|SERIALS?|WEB SHOWS?)\b/i.test(g.title);
  const visible=t=>!hidden.includes(t.type+'.'+t.categoryId);
  const onAir=t=>t.type==='itv';
  function read(n,d){try{return JSON.parse(localStorage.getItem('indi.'+n))||d;}catch(e){return d;}}
  function write(n,v){try{localStorage.setItem('indi.'+n,JSON.stringify(v));}catch(e){tell('TV storage is full. Your changes will last for this session.');}}
  function forget(){['account','history','saved','hidden','positions'].forEach(k=>{try{localStorage.removeItem('indi.'+k);}catch(e){}});}
  function tell(t,ms){clearTimeout(noticeTimer);notice.textContent=t||'';if(t)noticeTimer=setTimeout(()=>tell(''),ms||3200);}
  function errorText(e){return e&&typeof e.code==='string'&&e.message?e.message:'This request failed. Please try again.';}
  function clock(ms){const d=ms?new Date(ms):new Date(),h=d.getHours();return (h%12||12)+':'+('0'+d.getMinutes()).slice(-2)+(h>=12?' PM':' AM');}
  function elapsed(ms){const s=Math.floor(ms/1000);return (s>=3600?Math.floor(s/3600)+':':'')+('0'+Math.floor(s/60)%60).slice(-2)+':'+('0'+s%60).slice(-2);}
  function fresh(page,extra){return Object.assign({page:page,z:'nav',x:0,start:0,offset:0,side:0,sideStart:0,query:'',status:''},extra);}
  function go(v,push){tell('');if(push)stack.push(state);else stack=[];state=v;paint();}
  function back(){
    if(nowPlaying){serial++;nowPlaying=0;tell('');return;}
    if(state.page==='connecting'){attempt++;if(portal)portal.close();signIn();return;}
    if(stack.length){tell('');state=stack.pop();paint();return;}
    if(state.page!=='home'&&state.page!=='login'){section('home');return;}
    if(state.page==='home'&&state.z!=='nav'){focus('nav',0);return;}
    if(Date.now()-exitTime>2500){exitTime=Date.now();tell('Press Back again to exit',2500);return;}
    if(portal)portal.close();
    window.close();
  }
  function zone(z){if(!zones[z])zones[z]=[];return zones[z];}
  function attr(z,fn){const a=zone(z),i=a.length;a.push(fn);return ' data-z="'+z+'" data-x="'+i+'" tabindex="-1"';}
  function btn(z,label,fn,cls){return '<button class="'+(cls||'')+'"'+attr(z,fn)+'>'+label+'</button>';}
  function action(z,label,fn,primary){return btn(z,esc(label),fn,'action'+(primary?' primary':''));}
  function focus(z,x){
    if(!zones[z]||!zones[z].length){z=Object.keys(zones).find(k=>zones[k].length);x=0;}
    if(z===undefined)return;
    x=Math.max(0,Math.min(x||0,zones[z].length-1));
    const el=screen.querySelector('[data-z="'+z+'"][data-x="'+x+'"]');
    if(!el)return;
    state.z=z;state.x=x;
    const last=screen.querySelector('.focus');if(last)last.classList.remove('focus');
    el.classList.add('focus');
    if(el.parentNode.classList.contains('strip')){
      const bar=el.parentNode,r=el.getBoundingClientRect(),b=bar.getBoundingClientRect();
      if(r.right>b.right)bar.scrollLeft+=Math.ceil(r.right-b.right);
      if(r.left<b.left)bar.scrollLeft+=Math.floor(r.left-b.left);
    }
  }
  function choose(){state.waitingGrid=false;const list=zones[state.z];if(list&&list[state.x])list[state.x]();}
  function field(z,id,value,placeholder,max,secret){
    return '<input id="'+id+'" autocomplete="off" autocapitalize="off" spellcheck="false" type="'+(secret?'password':'text')+'" maxlength="'+max+'" value="'+esc(value)+'" placeholder="'+esc(placeholder)+'"'+attr(z,()=>document.getElementById(id).focus())+'>';
  }
  function signIn(message){
    stack=[];
    const v=fresh('login',{z:'mac',status:message||''});
    state=v;paint();
  }
  function login(){
    return '<section class="entry">'+logo+'<div class="form"><div class="eyebrow">Stalker &nbsp; / &nbsp; Ministra</div>'+
      '<h1>Connect your portal</h1><p>Enter the MAC address registered with your provider.</p>'+
      '<label for="url">Portal URL</label>'+field('url','url',draft.url,'https://',512)+
      '<label for="mac">MAC address</label>'+field('mac','mac',draft.mac,'Six pairs of letters and numbers',17,true)+
      '<label for="sn">Serial number &nbsp; · &nbsp; Optional</label>'+field('sn','sn',draft.sn,'Only if your provider requires it',64,true)+
      '<div class="buttons">'+action('enter','Connect',connect,true)+action('enter',account?'Forget account':'Clear details',()=>{if(account){go(fresh('logout',{origin:'settings',z:'confirm'}),true);return;}draft={url:window.IndiDefaultPortal,mac:'',sn:''};signIn();})+'</div>'+
      (state.status?'<div class="status">'+esc(state.status)+'</div>':'<small>After sign-in, this TV will reconnect automatically.</small>')+'</div></section>';
  }
  function updateDraft(){
    if(state.page!=='login')return;
    ['url','mac','sn'].forEach(n=>draft[n]=document.getElementById(n).value.trim());
  }
  function resetCatalog(){groups={itv:[],vod:[],series:[]};cache=new Map();queue=[];}
  async function connect(){
    updateDraft();
    const n=++attempt;
    if(portal)portal.close();
    resetCatalog();stack=[];loading=true;
    const raw=draft.mac.replace(/[:\s-]/g,'').toUpperCase();
    if(/^[A-F0-9]{12}$/.test(raw))draft.mac=raw.match(/../g).join(':');
    const config=Object.assign({},draft);
    const stage=t=>{if(n===attempt&&state.page==='connecting'){state.status=t;paint();}};
    go(fresh('connecting',{status:'Opening your portal'}));
    let timer;
    try{
      portal=new window.IndiPortal(config,stage);
      timer=setTimeout(()=>{if(n===attempt&&state.page==='connecting'){attempt++;portal.close();signIn('The portal did not respond in time. Check your connection and try again.');}},48000);
      const live=await portal.connect();
      if(n!==attempt)return;
      clearTimeout(timer);
      if(!account||account.mac!==config.mac||account.url!==config.url||account.sn!==config.sn)forget();
      account=Object.assign({},config);write('account',account);
      hidden=read('hidden',[]);history=read('history',[]);saved=read('saved',[]);positions=read('positions',{});
      groups.itv=live.groups;
      const s=source('itv','*');append(s,live);
      section('home');
      const categories=async t=>{try{const g=await portal.categories(t);if(n===attempt){groups[t]=g;refresh();}}catch(e){if(n===attempt&&t==='vod')tell('Movies could not load. Open Settings to reconnect.');}};
      await Promise.all([categories('vod'),categories('series')]);
      if(n===attempt){loading=false;refresh();}
    }catch(e){if(n===attempt){if(portal)portal.close();signIn(errorText(e));}}
    finally{clearTimeout(timer);}
  }
  function groupList(type){
    let list=groups[type]||[];
    if(type==='series'&&!list.length)list=groups.vod.filter(seriesGroup);
    return list.filter(g=>!hidden.includes(key(g)));
  }
  function source(type,id,query){
    const k=JSON.stringify([type,id||'*',query||'']);
    let s=cache.get(k);
    if(s){cache.delete(k);cache.set(k,s);return s;}
    s={type:type,id:id||'*',q:query||'',rows:[],page:0,more:true,total:-1,fetching:false,seen:new Set(),from:0};
    cache.set(k,s);
    if(cache.size>36){for(const pair of cache){if(!pair[1].fetching&&(pair[1].id!=='*'||pair[1].q)){cache.delete(pair[0]);break;}}}
    return s;
  }
  function append(s,response){
    s.page++;s.more=response.hasMore;s.total=response.total;
    let added=0;
    response.items.forEach(t=>{if(!s.seen.has(key(t))){s.seen.add(key(t));s.rows.push(t);added++;}});
    const pageId=response.items.map(key).join('|');
    if(pageId&&pageId===s.prevPage)s.more=false;
    s.prevPage=pageId;
    s.blank=added?0:(s.blank||0)+1;
  }
  function requestMore(s,target){
    if(s.fetching||!s.more||s.problem||s.blank>=4||s.rows.filter(visible).length>=target)return;
    if(state.z==='side'&&state.deferUntil>Date.now()){
      clearTimeout(state.delay);
      const page=state;
      state.delay=setTimeout(()=>{if(state===page)refresh();},160);
      return;
    }
    s.fetching=true;
    const n=attempt;
    portal.listing(s.type,s.id,s.q,s.page+1).then(r=>{
      if(n!==attempt)return;
      append(s,r);s.fetching=false;refresh();
    },e=>{if(n!==attempt)return;s.problem=errorText(e);s.fetching=false;refresh();});
  }
  function resumeKey(t){return key(t)+(t.lastEpisode?'#'+t.lastEpisode:'');}
  function local(items){return {rows:items,more:false,total:items.length,page:1};}
  function allowed(t){
    return visible(t)&&portal.permitsCached(t);
  }
  function remember(list,t,limit){
    const item=Object.assign({},t,{data:{}});
    ['is_series','use_http_tmp_link','use_load_balancing','series','number','id'].forEach(n=>item.data[n]=t.data[n]);
    return [item].concat(list.filter(x=>key(x)!==key(t))).slice(0,limit);
  }
  function toggleSaved(t){
    const exists=saved.some(v=>key(t)===key(v));
    saved=exists?saved.filter(v=>key(t)!==key(v)):remember(saved,t,160);
    write('saved',saved);paint();tell(exists?'Removed from My list':'Added to My list');
  }
  function section(page){
    if(page==='mix')queue=queue.filter(allowed);
    const v=fresh(page,{z:'nav',x:Object.keys(names).indexOf(page)});
    if(page==='home'){v.z='filters';v.x=0;}
    if(page==='search'){v.z='query';v.x=0;}
    if(page==='settings'){v.z='pref';v.x=0;}
    if(page==='saved'){v.z='filters';v.x=0;}
    if(page==='mix'){v.z='confirm';v.x=1;}
    if(['itv','vod','series','guide'].includes(page)){v.z='side';v.x=0;}
    go(v);
  }
  function nav(){
    const p=state.origin||state.page;
    return '<header>'+logo+'<nav>'+Object.keys(names).map(k=>btn('nav',names[k],()=>section(k),p===k?'current':'')).join('')+
      '</nav><div class="clock">'+clock()+'</div></header>';
  }
  function title(name,right){return '<div class="sectionTitle"><h2>'+esc(name)+'</h2><small>'+esc(right)+'</small></div>';}
  function foot(description){return '<div class="foot"><span>'+description+'</span><span><kbd>Back</kbd> &nbsp;Return</span></div>';}
  function topic(t){
    const tag=(t.group+' '+t.name).toUpperCase();
    const rules=[/HINDI.*NEWS/,/CANADA|ONTARIO|TORONTO/,/WEATHER/,/CRICKET|IPL/,/FOOTBALL|SOCCER/,/BASKET|NBA/,/TENNIS/,/GUJARAT/,/MOVIE|FILM|CINEMA/,/MUSIC/,/RELIGI|TEMPLE|BHAKTI/];
    const i=rules.findIndex(r=>r.test(tag));
    return i<0?(/SPORT/.test(tag)?4:1):i===0?0:i+1;
  }
  function artwork(t){
    const idx=topic(t);
    let out=onAir(t)?'<div class="art" style="background-position:'+(idx%4*100/3)+'% '+(Math.floor(idx/4)*50)+'%"></div>':
      '<div class="fallback">'+esc(t.name.split(/\s+/).slice(0,2).map(a=>a.charAt(0)).join(''))+'</div>';
    if(t.art&&/^https?:\/\//i.test(t.art))out+='<img alt="" src="'+esc(t.art)+'"'+(onAir(t)?' class="station"':'')+'>';
    return out;
  }
  function card(t,z,select){
    const p=positions[resumeKey(t)],live=onAir(t),picked=queue.findIndex(i=>key(i)===key(t));
    const badge=live?'<span class="badge">'+(state.page==='pick'&&picked>=0?'✓ Slot '+(picked+1):'<span class="dot">●</span> '+esc(t.num||'Live'))+'</span>':'';
    const progress=p&&p.duration?'<div class="progress"><i style="width:'+Math.min(100,100*p.at/p.duration)+'%"></i></div>':'';
    return btn(z,artwork(t)+badge+'<div class="caption"><b>'+esc(t.name)+'</b>'+(live?'<small>'+esc(t.now||t.group)+'</small>':'')+'</div>'+progress,
      select,'card '+(live?'wide':'poster')+(state.page==='pick'&&picked>=0?' picked':''));
  }
  function placeholders(n,wide,loading){return ('<div class="card '+(wide?'wide':'poster')+(loading?' shimmer':' filler')+'"></div>').repeat(n);}
  function retry(s,z){return btn(z,'Try again',()=>{s.problem='';s.blank=0;paint();},'action');}
  function openItem(t,items){
    if(state.page==='pick'){
      const i=queue.findIndex(a=>key(a)===key(t));
      if(i>=0)queue.splice(i,1);else if(queue.length<4)queue.push(t);else tell('Choose a selected channel to remove it.');
      if(queue.length===4){state.z='wall';state.x=0;}
      paint();return;
    }
    if(t.lastEpisode&&positions[resumeKey(t)]&&state.page==='home'){play(t,t.lastEpisode,items);return;}
    if(onAir(t)&&state.page!=='guide'&&state.page!=='saved'){play(t,'',items);return;}
    detail(t,items);
  }
  function rail(z,name,s,wide){
    const size=wide?5:8,start=state[z+'Start']||0;
    requestMore(s,start+size);
    const items=s.rows.filter(visible),page=items.slice(start,start+size);
    if(!page.length&&!s.fetching&&!s.more)return '';
    state.rails[z]={s:s,size:size,count:items.length};
    const caption=s.problem?'Unavailable':s.fetching&&!page.length?'Loading…':(start?'From '+(start+1)+'  ·  ':'')+(items.length>start+size||s.more?'More  ›':'');
    let html=title(name,caption)+'<div class="rail">';
    if(!page.length&&(s.problem||s.blank>=4))html+=retry(s,z);
    else html+=page.map(t=>card(t,z,()=>openItem(t,items))).join('')+placeholders(size-page.length,wide,s.fetching);
    return html+'</div>';
  }
  function empty(heading,copy,button){return '<div class="empty"><h2>'+esc(heading)+'</h2><p>'+esc(copy)+'</p>'+(button||'')+'</div>';}
  function allGroups(){
    const live=groupList('itv'),films=groupList('vod'),shows=groups.series.filter(g=>!hidden.includes(key(g)));
    // Interleave the sections so a large TV lineup does not bury all movie filters.
    const result=[];for(let i=0;i<Math.max(live.length,films.length,shows.length);i++){
      [live[i],films[i],shows[i]].forEach(g=>{if(g)result.push(g);});
    }
    return result;
  }
  function chips(list,selected,callback){
    return '<div class="strip">'+list.map((g,i)=>btn('filters',esc(g.title),()=>callback(i,g),'chip'+(selected===i?' active':''))).join('')+'</div>';
  }
  function home(){
    const list=[{title:'For you'}].concat(allGroups());
    if(state.page==='group')state.filter=list.findIndex(g=>key(g)===key(state.group));
    const bar=chips(list,state.filter||0,(i,g)=>{
      if(i===0){section('home');return;}
      const current=state.page==='group';
      if(current)stack.pop();
      state=fresh('home',{z:'filters',x:i});
      go(fresh('group',{origin:'home',z:'g0',group:g,filter:i}),true);
    });
    let out='<div class="home">'+bar;
    if(state.page==='group'){
      const g=state.group;
      return out+grid(source(g.type,g.id),g.title,g.type==='itv',true)+'</div>';
    }
    out+=rail('r0','Live now',source('itv','*'),true);
    const cont=history.filter(t=>allowed(t)&&!onAir(t)&&positions[resumeKey(t)]);
    const shows=groupList('series'),films=groupList('vod');
    const firstFilm=films.find(g=>/LATEST|NEW RELEASE/i.test(g.title))||films.find(g=>!seriesGroup(g));
    const firstShow=shows[0];
    if(cont.length)out+=rail('r1','Continue watching',local(cont),false);
    else if(firstFilm)out+=rail('r1',firstFilm.title,source(firstFilm.type,firstFilm.id),false);
    else if(!loading)out+=rail('r1','Movies',source('vod','*'),false);
    else out+=title('Movies','Loading…')+'<div class="rail">'+placeholders(8,false,true)+'</div>';
    if(firstShow)out+=rail('r2',firstShow.title,source(firstShow.type,firstShow.id),false);
    else if(loading)out+=title('Series','Loading…')+'<div class="rail">'+placeholders(8,false,true)+'</div>';
    else if(firstFilm||cont.length)out+=rail('r2','Explore movies',source('vod','*'),false);
    else if(groupList('itv').length)out+=rail('r2',groupList('itv')[0].title,source('itv',groupList('itv')[0].id),true);
    return out+foot('<strong>OK</strong> Watch or open &nbsp; &nbsp; <strong>← →</strong> Browse &nbsp; &nbsp; <strong>↑</strong> Sections')+'</div>';
  }
  function guideRow(t,items,z){
    const now=t.now||'View schedule';
    return btn(z,'<strong>'+esc(t.num||'•')+'</strong><span>'+esc(t.name)+'</span><span><i>Now</i>'+esc(now)+'</span>',()=>detail(t,items),'guideItem');
  }
  function vDeferred(){return state.z==='side'&&state.deferUntil>Date.now();}
  function grid(s,heading,live,full,guide){
    const cols=guide?1:live?(full?5:4):(full?8:6),rows=guide?9:live?4:3;
    const limit=cols*rows;
    requestMore(s,state.start+limit+cols);
    const items=s.rows.filter(visible),total=s.total>=0&&(!hidden.length||s.id!=='*')?s.total:null;
    if(state.start>=items.length&&items.length&&!s.more)state.start=Math.max(0,Math.floor((items.length-1)/cols)*cols);
    const page=items.slice(state.start,state.start+limit);
    const hint=(page.length?(state.start+1)+'–'+(state.start+page.length)+(total!==null?' of '+total.toLocaleString():''):'')+(s.fetching?'   Loading…':s.problem?'   Try again':'');
    state.grid={s:s,count:items.length,cols:cols,rows:rows};
    let html=title(heading,hint);
    if(!page.length&&!s.fetching&&!(vDeferred()&&s.more)){
      return html+empty(s.problem?'Could not load titles':'No titles here',s.problem||'Choose another group or try a different search.',s.more?retry(s,'g0'):'');
    }
    for(let r=0;r<rows;r++){
      const chunk=page.slice(r*cols,(r+1)*cols),z='g'+r;
      if(guide){html+=chunk.map(t=>guideRow(t,items,z)).join('');continue;}
      html+='<div class="row">'+chunk.map(t=>card(t,z,()=>openItem(t,items))).join('')+placeholders(cols-chunk.length,live,s.fetching||vDeferred()&&s.more)+'</div>';
    }
    return html+foot('<strong>OK</strong> '+(guide?'View schedule':state.page==='pick'?'Add or remove':live?'Watch live':'Open title')+' &nbsp; &nbsp; <strong>CH + / −</strong> Page');
  }
  function changeSide(index,into){
    const v=state;
    v.deferUntil=into?0:Date.now()+130;
    v.side=Math.min(v.list.length-1,Math.max(0,index));v.start=0;
    if(v.side<v.sideStart)v.sideStart=v.side;
    if(v.side>=v.sideStart+11)v.sideStart=v.side-10;
    v.z=into?'g0':'side';v.x=into?0:v.side-v.sideStart;
    paint();
  }
  function catalog(){
    const v=state,pick=v.page==='pick',guide=v.page==='guide',type=(guide||pick)?'itv':v.page;
    const fallback=type==='series'&&groups.series.length===0;
    const list=groupList(type);
    if(!fallback)list.unshift({type:type,id:'*',title:'All '+(type==='itv'?'channels':type==='vod'?'movies':'series')});
    v.list=list;
    if(!list.length)return empty(loading?'Loading series…':'No series groups available',loading?'Looking for shows in your portal.':'This subscription may list shows in Movies.',action('redirect','Browse movies',()=>section('vod'),true));
    v.side=Math.min(v.side,list.length-1);
    const selected=list[v.side];
    const lineUp=queue.length?queue.map((t,i)=>(i+1)+'  '+t.name).join('     /     '):'Select two to four channels';
    let html=pick?'<div class="wall"><b class="selectedFeeds">'+esc(lineUp)+'</b>'+action('wall',queue.length>=2?'Watch & switch ('+queue.length+')':'Choose channels',startMix,queue.length>=2)+'</div>':'';
    html+='<section class="layout '+(pick?'pick':'')+'"><aside class="side"><h2>'+esc(guide?'TV guide':names[type])+'</h2>';
    list.slice(v.sideStart,v.sideStart+11).forEach((g,i)=>{
      const index=i+v.sideStart;
      html+=btn('side',esc(g.title),()=>changeSide(index,true),index===v.side?'active':'');
    });
    const s=source(selected.type,selected.id);
    html+='</aside><div class="catalog">'+grid(s,selected.title,type==='itv',false,guide)+'</div></section>';
    return html;
  }
  function searchNow(){
    const query=document.getElementById('term').value.trim();
    if(!query){tell('Enter a title, channel, number or group.');focus('query',0);return;}
    state.query=query;state.typed=query;state.start=0;state.z='filters';state.x=0;state.filter=0;
    Object.keys(state).filter(k=>/^r\dStart$/.test(k)).forEach(k=>delete state[k]);
    paint();
  }
  function searchSource(type,q){
    const s=source(type,'*',q);
    if(type==='itv'){
      const term=q.toLowerCase();
      for(const list of cache.values()){
        if(list===s||list.type!=='itv'||list.q)continue;
        list.rows.forEach(t=>{
          if((t.num===q||t.name.toLowerCase().includes(term)||t.now.toLowerCase().includes(term))&&!s.seen.has(key(t))){
            s.seen.add(key(t));s.rows.push(t);
          }
        });
      }
    }
    return s;
  }
  function search(){
    const q=state.query;
    let out='<div class="search">'+field('query','term',state.typed||q,'Channels, numbers, movies, series and groups',120)+action('submit','Search',searchNow,true)+'</div>';
    if(!q)return out+title('Browse by group','')+chips(allGroups(),-1,(_,g)=>go(fresh('groupOnly',{origin:'search',group:g,z:'g0'}),true))+
      rail('r0','Live now',source('itv','*'),true)+rail('r1','Movies',source('vod','*'),false);
    const filter=[{title:'Top results'},{type:'itv',title:'Channels'},{type:'vod',title:groups.series.length?'Movies':'Movies & shows'}];
    if(groups.series.length)filter.push({type:'series',title:'Series'});
    const matches=allGroups().filter(g=>g.title.toLowerCase().includes(q.toLowerCase()));
    out+=chips(filter.concat(matches),state.filter||0,(i,g)=>{
      if(g.id){go(fresh('groupOnly',{origin:'search',group:g,z:'g0'}),true);return;}
      state.start=0;state.filter=i;state.z='filters';state.x=i;paint();
    });
    const selected=filter[state.filter||0];
    if(selected&&selected.type)return out+'<div class="resultsGrid">'+grid(searchSource(selected.type,q),selected.title,selected.type==='itv',true)+'</div>';
    let rails='';
    filter.slice(1).forEach((g,i)=>rails+=rail('r'+i,g.title,searchSource(g.type,q),g.type==='itv'));
    return out+'<div class="searchResults">'+(rails||empty('No results for “'+q+'”','Try a shorter title or select a matching group.'))+'</div>';
  }
  function library(){
    const index=state.filter||0,items=(index>1?history:saved).filter(t=>allowed(t)&&onAir(t)===(index%2===0));
    const list=['Saved channels','Saved titles','Recent channels','Recent titles'].map(title=>({title:title}));
    return chips(list,index,i=>{state.filter=i;state.start=0;state.z='filters';state.x=i;paint();})+
      (items.length?grid(local(items),list[index].title,index%2===0,true):empty('Nothing here yet','Save a channel in Guide or add a movie from its details screen.',action('first','Browse live TV',()=>section('itv'),true)));
  }
  function detail(t,items){
    const v=fresh('detail',{origin:state.origin||state.page,z:'actions',item:t,items:items,programs:[],seasons:[],season:0,checking:false});
    const series=t.type==='series'||Number(t.data.is_series)===1||t.episodes.length>0;
    v.series=series;
    if(series||onAir(t)){
      v.checking=true;
      (series?portal.seasons(t):portal.guide(t)).then(rows=>{
        v.checking=false;
        if(series){
          v.seasons=rows.filter(r=>r.episodes.length||r.cmd);
          if(!v.seasons.length)v.status='No episodes were supplied for this series.';
        }else v.programs=rows;
        if(state===v)refresh();
      },e=>{v.checking=false;v.status=errorText(e);if(state===v)refresh();});
    }
    go(v,true);
  }
  function showDetail(){
    const v=state,t=v.item,live=onAir(t),p=positions[key(t)],isSaved=saved.some(item=>key(item)===key(t));
    let out='<section class="info"><div class="cover'+(live?' live':'')+'">'+artwork(t)+'</div><div class="details"><div class="eyebrow">'+esc(t.group)+'</div><h1>'+esc(t.name)+'</h1><p>'+esc(live?t.now:t.description)+'</p><div class="buttons">';
    if(!v.series){
      out+=action('actions',live?'▶  Watch live':p?'▶  Resume · '+elapsed(p.at):'▶  Play',()=>play(t,'',v.items),true);
      if(p&&!live)out+=action('actions','Start over',()=>play(t,'',v.items,true));
    }
    if(v.series&&v.seasons.length)out+=action('actions','Episodes',()=>focus('episodes',0),true);
    out+=action('actions',isSaved?'✓  In My list':'+  My list',()=>toggleSaved(t))+action('actions','Back',back)+'</div>';
    if(v.checking)out+='<p>Loading '+(live?'schedule':'episodes')+'…</p>';
    if(v.status)out+='<p>'+esc(v.status)+'</p>';
    if(live&&!v.checking&&!v.status){
      out+=title('On this channel','');
      const events=v.programs.filter(r=>!r.end||r.end>Date.now());
      out+=events.length?events.slice(0,5).map(r=>'<div class="guideItem"><span>'+esc(clock(r.start))+'</span><span>'+esc(r.title)+'</span></div>').join(''):'<p>No schedule available.</p>';
    }
    if(v.series&&v.seasons.length){
      const season=v.seasons[v.season];
      out+=chips(v.seasons.map((r,i)=>({title:r.name!==t.name?r.name:'Season '+(i+1)})),v.season,i=>{v.season=i;v.offset=0;v.z='episodes';v.x=0;paint();});
      v.episodeList=season.episodes.length?season.episodes:[''];
      out+=v.episodeList.slice(v.offset,v.offset+5).map(ep=>{
        const pos=positions[key(season)+'#'+ep];
        return btn('episodes',esc(ep?'Episode '+ep+(pos?'    ·    Resume '+elapsed(pos.at):''):season.name),()=>play(season,ep,v.items),'episode');
      }).join('');
    }
    return out+'</div></section>';
  }
  function settings(){
    const pref=(label,value,fn)=>btn('pref','<small>'+esc(value)+'</small>'+esc(label),fn,'item');
    return '<div class="settings"><div class="eyebrow">Indi TV &nbsp; · &nbsp; LG webOS &nbsp; / &nbsp; 0.1.0</div><h1>Settings</h1><p>'+esc(new URL(account.url).hostname)+'</p><div class="controls">'+
      pref('Manage groups',hidden.length+' hidden',()=>go(fresh('manage',{origin:'settings',z:'filters'}),true))+
      pref('Refresh portal','Reload channels and groups',()=>{draft=Object.assign({},account);connect();})+
      pref('Edit portal','MAC ending in '+account.mac.slice(-2),()=>{draft=Object.assign({},account);go(fresh('login',{z:'mac'}),true);})+
      pref('Clear watch history','Remove viewing progress',()=>go(fresh('clear',{origin:'settings',z:'confirm'}),true))+
      pref('Sign out','Remove all local details',()=>go(fresh('logout',{origin:'settings',z:'confirm'}),true))+'</div></div>';
  }
  function manage(){
    const v=state,i=v.filter||0;
    v.options=groups[kinds[i]];
    let out=chips(kinds.map(t=>({title:names[t]})),i,j=>{v.offset=0;v.filter=j;v.z='filters';v.x=j;paint();})+title('Visible groups','OK to show or hide on this TV');
    if(!v.options.length)return out+empty('No separate groups','Shows may be included under Movies.');
    return out+v.options.slice(v.offset,v.offset+11).map(g=>{
      const off=hidden.includes(key(g));
      return btn('toggle','<small>'+(off?'Hidden':'Visible')+'</small>'+esc(g.title),()=>{
        hidden=off?hidden.filter(k=>k!==key(g)):hidden.concat(key(g));write('hidden',hidden);paint();
      },'item visibility');
    }).join('');
  }
  function confirm(){
    const clear=state.page==='clear',mix=state.page==='mix';
    const heading=mix?'Switch between games':clear?'Clear watch history?':'Sign out of Indi TV?';
    const copy=mix?'Pick two to four live channels. Use Up or Down while watching to switch between them. LG webOS plays one channel at a time. Press Back to edit your picks.':clear?'Remove recent channels and playback positions from this TV. Your saved titles will stay.':'This removes the account, saved titles, group settings and viewing history from this TV.';
    function proceed(){
      if(mix){go(fresh('pick',{z:'side',origin:'mix'}),true);return;}
      history=[];positions={};
      if(clear){write('history',history);write('positions',positions);back();return;}
      forget();attempt++;portal.close();resetCatalog();account=null;saved=[];hidden=[];stack=[];
      draft={url:window.IndiDefaultPortal,mac:'',sn:''};signIn();
    }
    const cancel=action('confirm',mix?'Back to Home':'Cancel',back);
    const ok=action('confirm',mix?'Choose channels':clear?'Clear history':'Sign out',proceed,true);
    return '<div class="settings"><div class="eyebrow">'+(mix?'Sports Mix':'This TV')+'</div><h1>'+heading+'</h1><p>'+copy+'</p><div class="buttons">'+cancel+ok+'</div></div>';
  }
  let serial=0;
  async function play(t,episode,items,restart){
    const id=++serial;nowPlaying=id;tell('Opening '+t.name+'…',25000);
    const live=onAir(t),k=key(t)+(episode?'#'+episode:'');
    try{
      const url=await portal.link(t,episode);
      if(id!==nowPlaying)return;
      nowPlaying=0;tell('');
      const pos=positions[k];
      const list=items.filter(i=>onAir(i)&&allowed(i));
      const index=list.findIndex(x=>key(x)===key(t));
      const options={
        url:url,live:live,title:t.name,
        subtitle:state.page==='pick'?'Sports Mix   '+(index+1)+' / '+list.length+'    ·    Up / Down to switch':episode?'Episode '+episode:live?t.now||t.group:t.group,
        resumeMs:!restart&&pos?pos.at:0,
        onProgress:(at,duration)=>{
          if(duration>0&&at>=duration*.97)delete positions[k];
          else if(at>2000)positions[k]={at:at,duration:duration};
          const ids=Object.keys(positions);if(ids.length>220)delete positions[ids[0]];
          write('positions',positions);
        },
        onClose:()=>{paint();},onRetry:()=>play(t,episode,items)
      };
      if(live&&index>=0&&list.length>1)options.onChannel=delta=>play(list[(index+delta+list.length)%list.length],'',list);
      window.IndiPlayer.open(options);
      history=remember(history,Object.assign({},t,{lastEpisode:episode}),80);write('history',history);
    }catch(e){if(id===nowPlaying||(!nowPlaying&&id===serial)){nowPlaying=0;tell(errorText(e));}}
  }
  function startMix(){
    queue=queue.filter(allowed);
    if(queue.length<2){tell('Pick at least two channels.');return;}
    play(queue[0],'',queue.slice());
  }
  function active(){return window.IndiPlayer.active();}
  function refresh(){
    clearTimeout(renderTimer);
    renderTimer=setTimeout(()=>{if(!active()&&document.activeElement.tagName!=='INPUT')paint();},25);
  }
  function paint(){
    const v=state;
    zones=Object.create(null);v.rails={};v.grid=null;
    let out='';
    if(v.page==='login')out=login();
    else if(v.page==='connecting')out='<section class="entry">'+logo+'<div class="form"><div class="spinner"></div><h1>'+esc(v.status)+'</h1><p>Press Back to cancel.</p></div></section>';
    else{
      if(v.page!=='logout')out=nav();
      switch(v.page){
        case 'home':case 'group':out+=home();break;
        case 'groupOnly':out+=grid(source(v.group.type,v.group.id),v.group.title,v.group.type==='itv',true);break;
        case 'itv':case 'vod':case 'series':case 'guide':case 'pick':out+=catalog();break;
        case 'search':out+=search();break;
        case 'saved':out+=library();break;
        case 'detail':out+=showDetail();break;
        case 'settings':out+=settings();break;
        case 'manage':out+=manage();break;
        case 'mix':case 'clear':case 'logout':out+=confirm();break;
      }
    }
    screen.innerHTML=out;
    if(v.z==='g0'&&!zones.g0){
      v.waitingGrid=!v.grid||v.grid.s.fetching;
      v.z=zones.side?'side':zones.filters?'filters':'nav';
      v.x=v.z==='side'?v.side-v.sideStart:v.filter||0;
    }
    if(v.waitingGrid&&zones.g0){v.z='g0';v.x=0;v.waitingGrid=false;}
    if(!zones[v.z]&&v.rails[v.z]){v.z=zones.filters?'filters':'nav';v.x=0;}
    focus(v.z,v.x);
    if(v.filter&&v.z!=='filters'){
      const chip=screen.querySelector('[data-z="filters"][data-x="'+v.filter+'"]');
      if(chip){const bar=chip.parentNode;bar.scrollLeft=Math.max(0,chip.offsetLeft-bar.offsetLeft-bar.clientWidth/2);}
    }
  }
  function moveList(name,list,per,delta){
    const i=state.x+delta;
    if(i<0&&state.offset>0){state.offset--;paint();return true;}
    if(i>=per&&state.offset+per<list.length){state.offset++;paint();return true;}
    if(i>=0&&i<zones[name].length){focus(name,i);return true;}
    return i>=0;
  }
  function pageGrid(delta,byPage){
    const v=state,g=v.grid;if(!g)return;
    const next=Math.max(0,v.start+g.cols*delta*(byPage?g.rows:1));
    if(next>=g.count||(!byPage&&delta>0&&v.start+g.cols*g.rows>=g.count)){
      if(g.s.problem||g.s.blank>=4){g.s.blank=0;g.s.problem='';requestMore(g.s,g.count+g.cols);tell('Loading more…');}
      else if(g.s.more){requestMore(g.s,g.count+g.cols);tell('Loading more…');}
      return;
    }
    v.start=next;
    if(byPage){v.z='g0';v.x=0;}
    paint();
  }
  function arrow(code){
    const v=state,z=v.z,x=v.x,vertical=code===38||code===40,d=code===38||code===37?-1:1;
    v.waitingGrid=false;
    if(!zones[z])return;
    if(z==='side'){
      if(vertical){
        if(v.side===0&&d<0){focus(zones.wall?'wall':'nav',zones.wall?0:Object.keys(names).indexOf(v.origin||v.page));return;}
        changeSide(v.side+d,false);
      }else if(d>0)changeSide(v.side,true);
      else focus('nav',Object.keys(names).indexOf(v.origin||v.page));
      return;
    }
    if(z==='query'&&code===39){focus('submit',0);return;}
    if(z==='submit'&&code===37){focus('query',0);return;}
    if(z==='nav'&&code===40){
      const next=Object.keys(zones).filter(k=>k!=='nav')[0];
      if(next)focus(next,next==='side'?v.side-v.sideStart:next==='filters'?v.filter||0:0);
      return;
    }
    if((z==='query'||z==='submit')&&vertical){
      if(d<0)focus('nav',Object.keys(names).indexOf('search'));
      else{const n=Object.keys(zones).find(k=>!['nav','query','submit'].includes(k));focus(n,0);}
      return;
    }
    if(z==='filters'&&v.page==='search'&&code===38){focus('query',0);return;}
    if(z==='toggle'&&vertical&&moveList(z,v.options,11,d))return;
    if(z==='episodes'&&vertical&&moveList(z,v.episodeList,5,d))return;
    if(z==='pref'&&vertical&&moveList(z,zones.pref,20,d))return;
    if(/^g\d+$/.test(z)&&v.grid){
      const r=Number(z.slice(1)),g=v.grid;
      if(vertical){
        if(r+d>=0&&zones['g'+(r+d)])focus('g'+(r+d),x);
        else if(d>0||v.start>0)pageGrid(d,false);
        else if(zones.side)focus('side',v.side-v.sideStart);
        else if(zones.filters)focus('filters',v.filter||0);
        else focus('nav',Object.keys(names).indexOf(v.origin||v.page));
      }else if(d<0&&x===0&&zones.side)focus('side',v.side-v.sideStart);
      else if(d>0&&x===zones[z].length-1&&zones['g'+(r+1)])focus('g'+(r+1),0);
      else if(d>0&&x===zones[z].length-1&&g.count>v.start+g.rows*g.cols){v.x=0;pageGrid(1,false);}
      else focus(z,x+d);
      return;
    }
    if(!vertical){
      const rail=v.rails[z];
      if(rail){
        const offset=z+'Start',start=v[offset]||0;
        if(x===0&&d<0&&start>0){v[offset]--;paint();return;}
        if(d>0&&x===zones[z].length-1){
          if(start+x+1<rail.count){v[offset]=start+1;paint();}
          else if(rail.s.more){rail.s.problem='';rail.s.blank=0;requestMore(rail.s,rail.count+rail.size);tell('Loading more…');}
          return;
        }
      }
      focus(z,x+d);return;
    }
    const keys=Object.keys(zones),next=keys[keys.indexOf(z)+d];
    if(!next)return;
    if(next==='nav')focus(next,Object.keys(names).indexOf(v.origin||v.page));
    else if(next==='filters')focus(next,v.filter||0);
    else if(next==='side')focus(next,v.side-v.sideStart);
    else focus(next,z==='filters'?0:x);
  }
  function keyboard(e){
    const code=e.keyCode||e.which,down=e.type==='keydown',isBack=[461,27,8].includes(code);
    if(active()){
      window.IndiPlayer.key(code,down);
      if([37,38,39,40,13,8,27,461,412,413,415,417,19,179,427,428].includes(code))e.preventDefault();
      return;
    }
    if(!down)return;
    const input=document.activeElement;
    if(input&&input.tagName==='INPUT'){
      if(code===13||code===461||code===27||code===38||code===40){
        e.preventDefault();input.blur();updateDraft();
        if(isBack)return;
        if(input.id==='term'&&code!==38&&code!==40){searchNow();return;}
        if(input.id==='mac'&&(code===13)){focus('enter',0);return;}
        arrow(code===38?38:40);
      }
      return;
    }
    if(isBack){e.preventDefault();if(!e.repeat)back();return;}
    if(nowPlaying||state.page==='connecting')return;
    if(code===13){e.preventDefault();if(!e.repeat)choose();}
    else if(code>=37&&code<=40){e.preventDefault();arrow(code);}
    else if([427,428,33,34].includes(code)){
      e.preventDefault();const d=code===427||code===33?-1:1;
      if(state.z==='side')changeSide(state.side+d*10,false);
      else if(state.grid)pageGrid(d,true);
    }
    else if(code===114){if(account&&state.page!=='login'&&state.page!=='logout')section('search');}
  }
  screen.addEventListener('click',e=>{
    const el=e.target.closest('[data-z]');
    if(!el||nowPlaying)return;
    focus(el.dataset.z,Number(el.dataset.x));
    if(el.tagName!=='INPUT')choose();
  });
  screen.addEventListener('input',e=>{
    if(e.target.id==='term')state.typed=e.target.value;
    else updateDraft();
  });
  screen.addEventListener('focusin',e=>{if(e.target.id==='mac'||e.target.id==='sn')e.target.type='text';});
  screen.addEventListener('focusout',e=>{if(e.target.id==='mac'||e.target.id==='sn')e.target.type='password';});
  screen.addEventListener('error',e=>{if(e.target.tagName==='IMG')e.target.style.display='none';},true);
  document.addEventListener('keydown',keyboard);document.addEventListener('keyup',keyboard);
  document.addEventListener('visibilitychange',()=>{if(document.hidden){serial++;nowPlaying=0;tell('');}});
  setInterval(()=>{const el=document.querySelector('.clock');if(el)el.textContent=clock();},30000);
  // LG's Magic Remote can scroll as well as click. Keep D-pad focus synchronized.
  let lastRoll=0;
  screen.addEventListener('wheel',e=>{
    if(active()||nowPlaying||document.activeElement.tagName==='INPUT'||!e.deltaY)return;
    e.preventDefault();
    if(Date.now()-lastRoll<90)return;
    lastRoll=Date.now();
    const target=e.target.closest('[data-z]');
    if(target&&target.dataset.z==='side'&&state.list){
      changeSide(state.sideStart+Number(target.dataset.x)+(e.deltaY>0?1:-1),false);
      return;
    }
    if(target)focus(target.dataset.z,Number(target.dataset.x));
    const along=state.z==='filters'||state.z==='nav'||state.rails[state.z];
    arrow(along?(e.deltaY>0?39:37):(e.deltaY>0?40:38));
  },{passive:false});
  account=read('account',null);
  draft=account?Object.assign({},account):{url:window.IndiDefaultPortal||'',mac:'',sn:''};
  state=fresh('boot');
  if(draft.url&&draft.mac)connect();else signIn();
})();
