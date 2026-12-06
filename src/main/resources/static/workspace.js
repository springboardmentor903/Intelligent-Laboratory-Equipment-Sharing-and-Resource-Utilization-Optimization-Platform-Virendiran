(() => {
  const host = document.querySelector('#workspace-panel');
  const menu = document.querySelector('#workspace-menu');
  const routeMessage = document.querySelector('#workspace-route-message');
  const accountLabel = document.querySelector('#workspace-account');
  const signOut = document.querySelector('#workspace-signout');
  const nativeHistory = window.history;
  const nativeDocument = window.document;
  const routePaths = new Set(['/','/index.html','/dashboard.html','/bookings.html','/monitoring.html','/utilization.html','/my-waitlist.html','/approvals.html','/sharing.html','/analytics.html','/partnership.html','/admin.html','/institution-admin-login.html','/maintenance.html','/finance.html','/notifications.html','/notification-preferences.html','/profile.html','/researcher-dashboard.html','/manager-dashboard.html','/institution-dashboard.html','/department-dashboard.html','/technician-dashboard.html','/access-center.html','/reports.html']);
  const routeIds = {'/':'login','/index.html':'login','/dashboard.html':'catalog','/bookings.html':'bookings','/monitoring.html':'monitoring','/utilization.html':'utilization','/my-waitlist.html':'waitlist','/approvals.html':'approvals','/sharing.html':'sharing','/analytics.html':'analytics','/partnership.html':'partnership','/admin.html':'admin','/institution-admin-login.html':'institution-admin-login','/maintenance.html':'maintenance','/finance.html':'finance','/notifications.html':'notifications','/notification-preferences.html':'notification-preferences','/profile.html':'profile','/researcher-dashboard.html':'researcher-dashboard','/manager-dashboard.html':'manager-dashboard','/institution-dashboard.html':'institution-dashboard','/department-dashboard.html':'department-dashboard','/technician-dashboard.html':'technician-dashboard','/access-center.html':'access-center','/reports.html':'reports'};
  let user = null;
  let systemAdmin = false;
  let virtualUrl = new URL('/dashboard.html', location.origin);
  let revision = 0;

  const links = [
    {group:'My workspace',label:'Access Center',url:'/access-center.html',roles:['INSTITUTION_ADMIN','DEPARTMENT_HEAD','LAB_TECHNICIAN','LAB_MANAGER'],system:true},
    {group:'My workspace',label:'Dashboard',url:'/researcher-dashboard.html',roles:['RESEARCHER_STUDENT']},
    {group:'My workspace',label:'Lab Manager dashboard',url:'/manager-dashboard.html',roles:['LAB_MANAGER']},
    {group:'My workspace',label:'Department Head dashboard',url:'/department-dashboard.html',roles:['DEPARTMENT_HEAD']},
    {group:'My workspace',label:'Technician dashboard',url:'/technician-dashboard.html',roles:['LAB_TECHNICIAN']},
    {group:'My workspace',label:'Institution dashboard',url:'/institution-dashboard.html',roles:['INSTITUTION_ADMIN'],system:true},
    {group:'Milestone 3 · Dashboards and Reports',label:'Reports and exports',url:'/reports.html',roles:['INSTITUTION_ADMIN','LAB_MANAGER','DEPARTMENT_HEAD'],system:true},
    {group:'Milestone 1 · Resource platform',label:'Equipment catalog and details',url:'/dashboard.html',roles:'signed'},
    {group:'Session 1 · Usage Tracking and Live Monitoring',label:'Booking calendar and My Bookings',url:'/bookings.html',roles:['RESEARCHER_STUDENT','DEPARTMENT_HEAD']},
    {group:'Session 1 · Usage Tracking and Live Monitoring',label:'Live Monitoring',url:'/monitoring.html',roles:'signed'},
    {group:'Session 2 · Utilization Analytics',label:'Utilization Analytics',url:'/utilization.html',roles:['INSTITUTION_ADMIN','LAB_MANAGER','DEPARTMENT_HEAD'],system:true},
    {group:'Session 3 · Waitlist and Recurring Bookings',label:'My Waitlist',url:'/my-waitlist.html',roles:['RESEARCHER_STUDENT','DEPARTMENT_HEAD']},
    {group:'Session 3 · Waitlist and Recurring Bookings',label:'Booking Approvals',url:'/approvals.html',roles:['INSTITUTION_ADMIN','LAB_MANAGER'],system:true},
    {group:'Session 4 · Inter-Institution Sharing',label:'Shared Equipment',url:'/sharing.html#discover',roles:'signed'},
    {group:'Session 4 · Inter-Institution Sharing',label:'My Requests',url:'/sharing.html?requestView=mine#requests',roles:['RESEARCHER_STUDENT','DEPARTMENT_HEAD'],requireInstitution:true},
    {group:'Session 4 · Inter-Institution Sharing',label:'Department Requests',url:'/sharing.html?requestView=department#requests',roles:['DEPARTMENT_HEAD'],requireInstitution:true},
    {group:'Session 4 · Inter-Institution Sharing',label:'Outgoing Requests · first review',url:'/sharing.html?requestView=outgoing#requests',roles:['INSTITUTION_ADMIN'],requireInstitution:true},
    {group:'Session 4 · Inter-Institution Sharing',label:'Incoming Requests · final decision',url:'/sharing.html?requestView=incoming#requests',roles:['INSTITUTION_ADMIN'],requireInstitution:true},
    {group:'Session 4 · Inter-Institution Sharing',label:'Agreements',url:'/sharing.html#agreements',roles:['INSTITUTION_ADMIN'],system:true,requireInstitution:true},
    {group:'Session 4 · Inter-Institution Sharing',label:'My Shared Access and Usage Fees',url:'/sharing.html#agreements',roles:['RESEARCHER_STUDENT','DEPARTMENT_HEAD'],requireInstitution:true},
    {group:'Session 4 · Inter-Institution Sharing',label:'Shared Schedule',url:'/sharing.html#schedule',roles:'signed',requireInstitution:true},
    {group:'Session 5 · Sharing Analytics and Partnership Reports',label:'Sharing Analytics',url:'/analytics.html',roles:['INSTITUTION_ADMIN'],system:true},
    {group:'Session 5 · Sharing Analytics and Partnership Reports',label:'Partnership Report',url:'/analytics.html#partners',roles:['INSTITUTION_ADMIN'],system:true},
    {group:'Milestone 3 · Maintenance and Downtime',label:'Maintenance center',url:'/maintenance.html',roles:['RESEARCHER_STUDENT','DEPARTMENT_HEAD','LAB_TECHNICIAN','LAB_MANAGER','INSTITUTION_ADMIN'],requireInstitution:true},
    {group:'Milestone 3 · Maintenance and Downtime',label:'My Tasks',url:'/maintenance.html?view=tasks',roles:['LAB_TECHNICIAN'],requireInstitution:true},
    {group:'Milestone 3 · Usage Costs and Billing',label:'Usage costs and invoices',url:'/finance.html',roles:['RESEARCHER_STUDENT','DEPARTMENT_HEAD','INSTITUTION_ADMIN'],system:true,requireInstitution:true},
    {group:'Milestone 3 · Notifications and Alerts',label:'Notification Center',url:'/notifications.html',roles:['RESEARCHER_STUDENT','DEPARTMENT_HEAD','LAB_TECHNICIAN','LAB_MANAGER','INSTITUTION_ADMIN'],requireInstitution:false},
    {group:'Milestone 3 · Notifications and Alerts',label:'Notification preferences',url:'/notification-preferences.html',roles:['RESEARCHER_STUDENT','DEPARTMENT_HEAD','LAB_TECHNICIAN','LAB_MANAGER','INSTITUTION_ADMIN']},
    {group:'My account',label:'Profile',url:'/profile.html',roles:['RESEARCHER_STUDENT','DEPARTMENT_HEAD','LAB_TECHNICIAN','LAB_MANAGER','INSTITUTION_ADMIN']},
    {group:'Administration',label:'Institution and system administration',url:'/admin.html',roles:['INSTITUTION_ADMIN','LAB_MANAGER'],system:true},
    {group:'Administration',label:'Sign in / create account',url:'/index.html',roles:'anonymous'},
    {group:'Administration',label:'Institution Administrator sign in',url:'/institution-admin-login.html',roles:'admin-login'},
    {group:'Administration',label:'System Administrator sign in',url:'/admin.html',roles:'admin-login'}
  ];

  function allowed(item){
    if(item.roles==='signed')return Boolean(systemAdmin||user&&(item.requireInstitution?user.institutionId:user));
    if(item.roles==='anonymous')return !user&&!systemAdmin;
    if(item.roles==='admin-login')return !systemAdmin&&!user;
    if(systemAdmin)return Boolean(item.system);
    if(item.requireInstitution&&!user?.institutionId)return false;
    return Boolean(user&&Array.isArray(item.roles)&&item.roles.includes(user.role));
  }
  function renderMenu(){
    menu.className='workspace-app-menu';menu.replaceChildren();
    let currentGroup=null,groupItems=null;
    for(const item of links){if(!allowed(item))continue;if(item.group!==currentGroup){currentGroup=item.group;const group=document.createElement('section');group.className='workspace-nav-group';const heading=document.createElement('h2');heading.className='workspace-nav-group-title';heading.textContent=currentGroup;groupItems=document.createElement('div');groupItems.className='workspace-nav-group-items';group.append(heading,groupItems);menu.append(group);}const button=document.createElement('button');button.type='button';button.textContent=item.label;button.dataset.route=item.url;const itemUrl=new URL(item.url,location.origin);const samePage=routeIds[virtualUrl.pathname]===routeIds[itemUrl.pathname];const sameView=itemUrl.pathname!=='/sharing.html'||(itemUrl.hash===virtualUrl.hash&&(itemUrl.searchParams.get('requestView')||'')===(virtualUrl.searchParams.get('requestView')||''));if(samePage&&sameView&&item.url!=='/index.html'){button.classList.add('active');}button.addEventListener('click',()=>navigate(item.url));groupItems.append(button);}
  }
  async function refreshIdentity(){
    user=null;systemAdmin=false;
    try{const response=await fetch('/api/auth/me',{credentials:'same-origin'});if(response.ok){const data=await response.json();user=data.user||null;}}
    catch{}
    if(!user){try{const response=await fetch('/api/admin/session',{credentials:'same-origin'});systemAdmin=response.ok;}catch{}}
    accountLabel.textContent=systemAdmin?'System Administrator':user?.name||'Not signed in';signOut.hidden=!(user||systemAdmin);renderMenu();
  }
  function publishRoute(replace=false){const route=`${virtualUrl.pathname}${virtualUrl.search}${virtualUrl.hash}`;const address=`${location.pathname}${location.search}#${encodeURIComponent(route)}`;if(replace)nativeHistory.replaceState(null,'',address);else nativeHistory.pushState(null,'',address);}
  function updateVirtualUrl(value,replace=false){try{virtualUrl=new URL(value,virtualUrl);if(routePaths.has(virtualUrl.pathname))publishRoute(replace);}catch{}renderMenu();}
  function decodeRoute(){if(!location.hash||location.hash==='#')return null;try{return decodeURIComponent(location.hash.slice(1));}catch{return location.hash.slice(1);}}
  function routeAllowed(id){
    if(id==='login')return !user&&!systemAdmin;
    if(id==='institution-admin-login')return !user&&!systemAdmin;
    if(id==='maintenance')return Boolean(user&&user.institutionId&&['RESEARCHER_STUDENT','DEPARTMENT_HEAD','LAB_TECHNICIAN','LAB_MANAGER','INSTITUTION_ADMIN'].includes(user.role));
    if(id==='finance')return Boolean(systemAdmin||user&&user.institutionId&&['RESEARCHER_STUDENT','DEPARTMENT_HEAD','INSTITUTION_ADMIN'].includes(user.role));
    if(id==='notifications'||id==='notification-preferences'||id==='profile')return Boolean(user);
    if(id==='researcher-dashboard')return Boolean(user&&user.role==='RESEARCHER_STUDENT');
    if(id==='access-center')return Boolean(systemAdmin||user&&['INSTITUTION_ADMIN','DEPARTMENT_HEAD','LAB_TECHNICIAN','LAB_MANAGER'].includes(user.role));
    if(id==='manager-dashboard')return Boolean(user&&user.role==='LAB_MANAGER');
    if(id==='department-dashboard')return Boolean(user&&user.role==='DEPARTMENT_HEAD');
    if(id==='technician-dashboard')return Boolean(user&&user.role==='LAB_TECHNICIAN');
    if(id==='institution-dashboard')return Boolean(systemAdmin||user&&user.role==='INSTITUTION_ADMIN');
    if(id==='reports')return Boolean(systemAdmin||user&&['INSTITUTION_ADMIN','LAB_MANAGER','DEPARTMENT_HEAD'].includes(user.role));
    if(id==='catalog'||id==='monitoring'||id==='sharing')return Boolean(user||systemAdmin);
    if(id==='bookings'||id==='waitlist')return Boolean(user&&['RESEARCHER_STUDENT','DEPARTMENT_HEAD'].includes(user.role));
    if(id==='utilization')return systemAdmin||Boolean(user&&['INSTITUTION_ADMIN','LAB_MANAGER','DEPARTMENT_HEAD'].includes(user.role));
    if(id==='approvals')return systemAdmin||Boolean(user&&['INSTITUTION_ADMIN','LAB_MANAGER'].includes(user.role));
    if(id==='analytics'||id==='partnership')return systemAdmin||Boolean(user&&user.role==='INSTITUTION_ADMIN');
    if(id==='admin')return !user||systemAdmin||['INSTITUTION_ADMIN','LAB_MANAGER'].includes(user.role);
    return false;
  }
  function setNotice(text,error=false){routeMessage.textContent=text||'';routeMessage.classList.toggle('error',error);}
  function defaultRoute(){if(systemAdmin||user&&['INSTITUTION_ADMIN','DEPARTMENT_HEAD','LAB_TECHNICIAN','LAB_MANAGER'].includes(user.role))return '/access-center.html';return user?'/dashboard.html':'/index.html';}
  function addAssets(parsed){
    for(const link of parsed.querySelectorAll('link[rel="stylesheet"][href]')){const href=new URL(link.href,location.origin).href;if(![...document.querySelectorAll('head link[data-workspace-style]')].some(x=>x.dataset.workspaceStyle===href)){const copy=document.createElement('link');copy.rel='stylesheet';copy.href=href;copy.dataset.workspaceStyle=href;document.head.append(copy);}}
    for(const style of parsed.querySelectorAll('style')){const key=style.textContent;if(![...document.querySelectorAll('head style[data-workspace-style]')].some(x=>x.dataset.workspaceStyle===key)){const copy=document.createElement('style');copy.dataset.workspaceStyle=key;copy.textContent=key;document.head.append(copy);}}
  }
  function scopedDocument(panel){
    return new Proxy(nativeDocument,{get(target,key){if(key==='querySelector')return selector=>panel.querySelector(selector);if(key==='querySelectorAll')return selector=>panel.querySelectorAll(selector);if(key==='getElementById')return id=>panel.querySelector(`#${CSS.escape(id)}`);if(key==='addEventListener')return(type,...args)=>type==='visibilitychange'?target.addEventListener(type,...args):panel.addEventListener(type,...args);if(key==='removeEventListener')return(type,...args)=>type==='visibilitychange'?target.removeEventListener(type,...args):panel.removeEventListener(type,...args);if(key==='hidden')return target.hidden;if(key==='body')return target.body;const value=Reflect.get(target,key,target);return typeof value==='function'?value.bind(target):value;}});
  }
  function locationProxy(){return new Proxy({}, {get(_target,key){if(key==='href')return virtualUrl.href;if(key==='origin')return virtualUrl.origin;if(key==='pathname')return virtualUrl.pathname;if(key==='search')return virtualUrl.search;if(key==='hash')return virtualUrl.hash;if(key==='assign'||key==='replace')return value=>navigate(value,key==='replace');return virtualUrl[key];},set(_target,key,value){if(key==='href'){navigate(value);return true;}if(key==='hash'){const next=new URL(virtualUrl);next.hash=value;updateVirtualUrl(next.href,true);return true;}if(key==='search'){const next=new URL(virtualUrl);next.search=value;updateVirtualUrl(next.href,true);return true;}return false;}});}
  function windowProxy(doc){const loc=locationProxy(),hist=historyProxy();return new Proxy(window,{get(target,key){if(key==='location')return loc;if(key==='history')return hist;if(key==='document')return doc;const value=Reflect.get(target,key,target);return typeof value==='function'?value.bind(target):value;},set(target,key,value){if(key==='location'){navigate(value);return true;}return Reflect.set(target,key,value,target);}});}
  function historyProxy(){return {replaceState(state,title,url){if(url!==undefined&&url!==null)updateVirtualUrl(url,true);else nativeHistory.replaceState(state,title);},pushState(state,title,url){if(url!==undefined&&url!==null)updateVirtualUrl(url,false);else nativeHistory.pushState(state,title);},go:(...args)=>nativeHistory.go(...args),back:()=>nativeHistory.back(),forward:()=>nativeHistory.forward()};}
  async function executePageScripts(parsed,panel,token){
    const scripts=[...parsed.querySelectorAll('script[src]')].map(script=>script.getAttribute('src')).filter(src=>src&&!src.includes('shared-ui.js'));
    for(const src of scripts){if(token!==revision)return;const url=new URL(src,location.origin);const response=await fetch(url.href,{credentials:'same-origin'});if(!response.ok)throw new Error(`Could not load page script ${url.pathname}.`);const source=await response.text();const doc=scopedDocument(panel),run=new Function('document','window','location','history',source);run(doc,windowProxy(doc),locationProxy(),historyProxy());}
  }
  async function navigate(value,replace=false){
    let target;try{target=new URL(value,virtualUrl);}catch{target=new URL('/dashboard.html',location.origin);}
    if(target.pathname==='/workspace.html'){const embedded=target.hash?decodeURIComponent(target.hash.slice(1)):null;if(embedded){try{target=new URL(embedded,location.origin);}catch{target=new URL('/dashboard.html',location.origin);}}else target=new URL('/dashboard.html',location.origin);}
    if(target.pathname==='/')target=new URL(defaultRoute(),location.origin);
    if(target.pathname==='/index.html'&&(user||systemAdmin))target=new URL(defaultRoute(),location.origin);
    if(!routePaths.has(target.pathname)){window.location.assign(target.href);return;}
    virtualUrl=target;publishRoute(replace);renderMenu();const token=++revision;const id=routeIds[target.pathname];
    await refreshIdentity();if(!routeAllowed(id)){if(!user&&!systemAdmin){virtualUrl=new URL('/index.html',location.origin);publishRoute(true);renderMenu();return navigate(virtualUrl.href,true);}host.replaceChildren();setNotice('Your account role does not have access to this page.',true);return;}
    if(host.firstElementChild?.dataset.route===target.href){setNotice('');return;}setNotice('Loading page...');
    try{const response=await fetch(target.pathname,{credentials:'same-origin'});if(!response.ok)throw new Error(`Could not load ${target.pathname} (${response.status}).`);const html=await response.text();const parsed=new DOMParser().parseFromString(html,'text/html');addAssets(parsed);const panel=document.createElement('section');panel.className='workspace-panel';panel.dataset.page=id;panel.dataset.route=target.href;const body=parsed.body;document.body.className=`workspace-app ${body.className||''}`.trim();for(const child of [...body.childNodes]){if(child.nodeType===1&&child.tagName==='SCRIPT')continue;panel.append(document.importNode(child,true));}panel.querySelectorAll('.workspace-nav').forEach(header=>header.classList.add('workspace-panel-legacy-nav'));await executePageScripts(parsed,panel,token);if(token!==revision)return;host.replaceChildren(panel);setNotice('');const fragment=target.hash.slice(1);if(fragment){setTimeout(()=>panel.querySelector(`#${CSS.escape(fragment)}`)?.scrollIntoView({behavior:'smooth',block:'start'}),50);}renderMenu();window.dispatchEvent(new CustomEvent('labresource:navigated',{detail:{route:target.pathname,authenticated:Boolean(user)}}));}
    catch(error){if(token!==revision)return;setNotice(error.message,true);}
  }
  document.addEventListener('click',event=>{const anchor=event.target.closest?.('a[href]');if(!anchor||event.defaultPrevented||anchor.target==='_blank'||event.metaKey||event.ctrlKey||event.shiftKey||event.altKey)return;let target;try{target=new URL(anchor.href,location.href);}catch{return;}if(target.origin!==location.origin||!routePaths.has(target.pathname))return;event.preventDefault();navigate(target.href);},true);
  document.querySelectorAll('[data-route]').forEach(button=>button.addEventListener('click',()=>navigate(button.dataset.route)));
  window.addEventListener('popstate',()=>{const route=decodeRoute();if(route)navigate(route,true);});
  window.addEventListener('labresource:navigate',event=>{if(event.detail)navigate(event.detail);});
  window.addEventListener('labresource:session-changed',refreshIdentity);
  signOut.addEventListener('click',async()=>{try{await window.labResourceRemovePush?.()}catch{}await fetch('/api/auth/logout',{method:'POST',credentials:'same-origin'});await fetch('/api/admin/logout',{method:'POST',credentials:'same-origin'});user=null;systemAdmin=false;window.dispatchEvent(new CustomEvent('labresource:logout'));await navigate('/index.html',true);});
  (async()=>{await refreshIdentity();const route=decodeRoute()||defaultRoute();await navigate(route,true);})();
})();
