// Every control of the page, pressed in a phone-sized Chrome. Native is played by a small
// bridge that talks to a board/show object which behaves like the firmware/server.
const {chromium}=require('playwright');
(async()=>{const b=await chromium.launch();const errs=[];let ok=0,bad=0;
const t=(n,c,x='')=>{c?ok++:(bad++,console.log('FAIL',n,x))};
const p=await b.newPage({viewport:{width:393,height:851},hasTouch:true});p.on('pageerror',e=>errs.push(e.message));p.on('console',m=>m.type()=='error'&&errs.push(m.text()));
await p.addInitScript(()=>{window.log=[];window.J=null;window.K=[];window.lag=30;
 window.push=(done)=>onNative({event:'state',done:!!done,known:K,wifi:true,joya:J&&JSON.parse(JSON.stringify(J))});
 window.Native={send:s=>{const m=JSON.parse(s);if(m.do=='tick')return;log.push(m);if(m.do=='set'&&J)setTimeout(()=>{const k=m.key,v=m.value;
  if(J.type=='board'){ if(k=='name')J.name=v.trim(); else J[k]=+v|0; if(k=='effect'||k=='pal')J.auto=0;}
  else{ if(k=='program')J.program=v; if(k=='bri'){J.bri=+v;J.power=+v>0?1:0} if(k=='power'){J.power=J.power?0:1;J.bri=J.power?.5:0} if(k=='even')J.even=v=='1'; if(k=='favorite')J.favorites=J.favorites.includes(v)?J.favorites.filter(x=>x!=v):[...J.favorites,v];}
  if(k!='drop')push()},lag)}}});
await p.goto('file://'+require('path').resolve(process.argv[2]));
const ev=(f,a)=>p.evaluate(f,a), last=()=>ev(()=>log[log.length-1]), vis=s=>p.locator(s).isVisible(), w=ms=>p.waitForTimeout(ms);
const board=(o)=>p.evaluate(o=>{J=Object.assign({type:'board',kind:'badge',name:'Joya Badge 12AB',effect:2,pal:6,bri:64,speed:100,auto:1,power:1,map:1},o);K=[{name:J.name,kind:J.kind},{name:'Joya Bike 07',kind:'bike'},{name:'Joya grande',kind:'show'}];log.length=0;push()},o);
// nothing connected
await ev(()=>{K=[];push()}); t('home title',(await p.textContent('#homeTitle')).startsWith('No hay'));
t('no known box',!await vis('#knownBox')); t('no back',!await vis('#back'));
await p.tap('#near'); t('near asks join',(await last()).do=='join'); t('near title',(await p.textContent('#homeTitle'))=='Conectando…'); t('near disabled',await p.isDisabled('#near'));
await ev(()=>push()); t('news do not end the wait',(await p.textContent('#homeTitle'))=='Conectando…');
await ev(()=>{onNative({event:'error',text:'No me pude conectar.'});push(true)}); t('error ends wait',!await p.isDisabled('#near')); t('error shown',await vis('#toast'));
await p.tap('#wifi'); t('wifi',(await last()).do=='wifi'); await p.tap('#scan'); t('scan',(await last()).do=='scan'); await ev(()=>push(true));
// demo
await p.tap('#demo'); t('demo opens',await vis('#board')); let n=await ev(()=>log.length);
await p.tap('.eff:nth-child(5)'); await p.tap('#power'); await p.tap('#power'); await p.tap('#auto'); t('demo sends no change',await ev(()=>log.every(m=>m.do!='set')));
await board({}); t('demo stays put',(await p.textContent('#name'))=='Demo'); await p.tap('#who'); t('leaves demo',await vis('#home')); await ev(()=>push()); t('then the real one',(await p.textContent('#name'))=='Joya Badge 12AB'&&await vis('#board'));
// boards, all kinds
for (const [o,sync,map,tira] of [[{},0,1,0],[{sync:1},1,1,0],[{kind:'bike',name:'Joya Bike 03',shape:1,leds:60,join:1,ma:1000,max:300},1,1,1],[{kind:'tira',name:'Living',shape:0,leds:144,join:0,ma:500,max:300},1,0,1]]){
 await board(o);await w(50);const N=o.name||'badge'+(sync?' sync':'');
 t(N+' title',(await p.textContent('#name'))==(o.name||'Joya Badge 12AB')); t(N+' join',await vis('#join')==!!sync); t(N+' map',await vis('#map')==!!map);
 for(let i=1;i<=12;i++){await p.tap(`.eff:nth-child(${i})`);const m=await last();t(N+' effect '+i,m.key=='effect'&&m.value==String(i-1));}
 await w(60); t(N+' effect lit',await p.locator('.eff.on').count()==1&&(await p.getAttribute('#auto','aria-checked'))=='false');
 const np=await p.locator('.pal').count(); for(const i of [1,20,np]){await p.tap(`.pal:nth-child(${i})`);const m=await last();t(N+' pal '+i,m.key=='pal'&&m.value==String(i-1));}
 for(const k of ['auto','map','join','power']){ if(!await vis('#'+k))continue; const key=k=='join'?(o.sync!==undefined?'sync':'join'):k; const before=await ev(k=>J[k],key);
  await p.tap('#'+k);const m=await last();t(N+' '+k,m.key==key&&+m.value==(before?0:1),JSON.stringify(m)); await w(60); t(N+' '+k+' held',await p.evaluate(([k,v])=>J[k]==v,[key,before?0:1])); await p.tap('#'+k); await w(60);}
 for(const k of ['bri','speed']){const box=await p.locator('#'+k).boundingBox(); await p.locator('#'+k).scrollIntoViewIfNeeded(); const q=await p.locator('#'+k).boundingBox();
  await p.mouse.move(q.x+20,q.y+q.height/2);await p.mouse.down();for(let i=1;i<=10;i++){await p.mouse.move(q.x+q.width*i/10,q.y+q.height/2);await w(20)}await p.mouse.up();await w(60);const m=await last();t(N+' slider '+k,m.key==k&&+m.value==(k=='bri'?255:300),JSON.stringify(m)); t(N+' slider kept',await ev(k=>J[k],k)==+m.value)}
 await p.tap('#cfg summary'); t(N+' tira cfg',await vis('#tiraCfg')==!!tira);
 await p.fill('#nm','Joyá ñ');n=await ev(()=>log.length);await p.tap('#nmOk');t(N+' bad name refused',await ev(()=>log.length)==n&&await vis('#toast'));
 if(tira){await p.fill('#leds','999');await p.tap('#cfgOk');t(N+' bad leds refused',await ev(()=>log.length)==n);await p.fill('#leds','90');await p.fill('#ma','900');await p.tap('#cfgOk');await w(60);t(N+' leds+ma',await ev(()=>J.leds==90&&J.ma==900));
  await p.tap('#cfg summary');const s=await ev(()=>J.shape);await p.tap('#shape');await w(60);t(N+' shape',await ev(()=>J.shape)==(s?0:1)&&await vis('#map')==!s);}
 if(!await vis('#nm'))await p.tap('#cfg summary'); await p.fill('#nm','Joya Nueva 1');await p.tap('#nmOk');await w(60);t(N+' rename',await ev(()=>J.name)=='Joya Nueva 1'&&(await p.textContent('#name'))=='Joya Nueva 1');
 const x=await ev(()=>document.documentElement.scrollWidth-innerWidth);t(N+' no sideways scroll',x<=0,x);
}
// known list
await p.tap('#who');t('list',await vis('#home')&&await vis('#back'));await p.tap('#back');t('back',await vis('#ctl'));await p.tap('#who');
await p.tap('#known .row:nth-child(2)');let m=await last();t('join by name',m.do=='join'&&m.name=='Joya Bike 07');
await ev(()=>{J=Object.assign({},J,{name:'Joya Bike 07'});push(true)});t('joined opens it',await vis('#ctl'));await p.tap('#who');
await p.tap('#known .row:nth-child(3)');m=await last();t('big Joya from a board',m.do=='show'&&m.name=='Joya grande',JSON.stringify(m));
const lp=async s=>{const l=p.locator(s);await l.scrollIntoViewIfNeeded();const q=await l.boundingBox();await p.mouse.move(q.x+30,q.y+q.height/2);await p.mouse.down();await w(1000);await p.mouse.up()};
await p.evaluate(()=>push(true));await p.tap('#who');await p.tap('#scan');await ev(()=>push(true));t('found the same one: opens it',await vis('#ctl'));await p.tap('#who');await p.tap('#scan');await ev(()=>{onNative({event:'error',text:'no'});push(true)});t('not found: stays',await vis('#home'));
// show
const show=o=>p.evaluate(o=>{J=Object.assign({type:'show',kind:'show',name:'Joya grande',remote:true,bri:.5,power:1,program:'fire',programs:['Joya_BM23_art','aliveDots','fire','rainbow'],favorites:['fire'],even:true},o);log.length=0;push(true)},o);
await show({});t('show screen',await vis('#show')&&!await vis('#board'));t('favorite first',(await p.textContent('.prog:first-child')).startsWith('★'));
for(let i=1;i<=4;i++){const q=await p.getAttribute(`.prog:nth-child(${i})`,'data-p');await p.tap(`.prog:nth-child(${i})`);m=await last();t('program '+q,m.key=='program'&&m.value==q);}
await w(50);await lp('.prog[data-p=rainbow]');m=await last();t('favorite',m.key=='favorite'&&m.value=='rainbow');await w(60);t('star',(await p.textContent('.prog[data-p=rainbow]')).startsWith('★'));
await p.tap('#even');await w(50);t('even',await ev(()=>J.even)===false);await p.tap('#power');await w(50);t('off',await ev(()=>J.power)==0);await p.tap('#power');await w(50);t('on',await ev(()=>J.bri)==.5);
await p.locator('#sbri').fill('80');await w(60);t('show bri',await ev(()=>J.bri)==.8);
await ev(()=>log.length=0);await p.tap('#drop');t('drop tap',JSON.stringify(await ev(()=>log.map(m=>m.value)))=='[""]');await ev(()=>log.length=0);await lp('#drop');t('drop hold',JSON.stringify(await ev(()=>log.map(m=>m.value)))=='["","hold","release"]');
await p.tap('#full');t('full',(await last()).do=='remote');
await show({remote:false,favorites:[],even:undefined});await ev(()=>{delete J.even;push()});t('older warrolight: no drop, no even',!await vis('#drop')&&!await vis('#even'));
await p.tap('#who');await lp('#known .row:nth-child(2)');m=await last();t('forget',m.do=='forget'&&m.name=='Joya Bike 07');
await ev(()=>{J=null;push()});t('lost goes home',await vis('#home'));
console.log(`${ok} ok, ${bad} failed, page errors:`,errs);await b.close()})().catch(e=>{console.log('CRASH',e.message);process.exit(1)})
