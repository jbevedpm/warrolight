const {chromium}=require('playwright');(async()=>{const b=await chromium.launch();const p=await b.newPage({viewport:{width:1080,height:1920}});p.on('pageerror',e=>console.log('ERR',e.message));
await p.goto('file://'+__dirname+'/index.html?clean');await p.evaluate(()=>ready);
await p.evaluate(()=>{renderAt(5.0);renderAt(5.32);
 document.getElementById('fx').style.transform='translateY(-110px)';document.getElementById('bg').style.transform='translateY(-110px) scale(1.15)';const P=document.getElementById('phone');P.style.transform='translateY(872px) scale(.9)';const T=document.getElementById('texts');T.innerHTML=`
 <div style="position:absolute;left:0;right:0;bottom:0;height:760px;background:linear-gradient(transparent,#050505 48%)"></div>
 <div class="t" style="top:1512px;font-size:100px">Controlá tu Joya</div><div class="t s" style="top:1636px;font-size:48px;color:#c8c8c8">App para Badge, Bike y Joya grande</div>`});
await p.screenshot({path:'placa.png'});await b.close()})()
