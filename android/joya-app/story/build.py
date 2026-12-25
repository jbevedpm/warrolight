import json,re,base64
import os;os.chdir(os.path.dirname(os.path.abspath(__file__)));A='../app/src/main/'
b=lambda f:'data:font/woff2;base64,'+base64.b64encode(open(f,'rb').read()).decode()
h=open(A+'assets/index.html').read()
pre='''<script>(()=>{let now=0,id=1,T=[],R=[];Date.now=()=>1.7e12+now;window.requestAnimationFrame=f=>{R.push(f);return id++};
window.setTimeout=(f,d)=>{T.push([now+(d||0),f,id]);return id++};window.clearTimeout=i=>{T=T.filter(t=>t[2]!==i)};
window.__step=n=>{now=n;const d=T.filter(t=>t[0]<=n);T=T.filter(t=>t[0]>n);d.forEach(t=>t[1]());const r=R;R=[];r.forEach(f=>f(n))};
window.Native={send:s=>{const m=JSON.parse(s);if(m.do==='set'&&parent.applySet)parent.applySet(m.key,m.value)}}})()</script>'''
post='<script>window.__get=()=>({L:S&&S.type==="board"&&stage?stage.L:[],kind:S?S.kind:"",bri:S&&S.type==="board"?S.bri:255})</script>'
h=h.replace('system-ui,Roboto','Roboto').replace('<style>','<style>@font-face{font-family:Roboto;font-weight:100 900;src:url(%s)}::-webkit-scrollbar{display:none}'%b('roboto.woff2'),1)
h=h.replace('<script src="sims.js"></script><script src="app.js"></script>',pre+'<script>'+open(A+'assets/sims.js').read()+'</script><script>'+open(A+'assets/app.js').read()+'</script>'+post)
s=open('story.src.html').read()
js=json.dumps(h).replace('</','<\\/')
s=s.replace('@@APP@@',js).replace('@@PTS@@',open('pts.json').read().strip()).replace('@@AB@@',b('archivo-black-latin.woff2')).replace('@@AS@@',b('albert-sans-latin-wght.woff2'))
s=s.replace("window.renderAt=render;","window.renderAt=render;window.applySet=(k,v)=>{if(J&&J.type==='board'){J[k]=+v}};")
s=s.replace('@@GEM@@',re.search(r'class="gem".*?<path d="([^"]+)"',h,re.S).group(1))
for n in 'power prev next auto minus plus'.split(): s=s.replace('@@%s@@'%n,re.search('pathData="([^"]+)"',open(A+'res/drawable/ic_%s.xml'%n).read()).group(1))
s=s.replace("@font-face{font-family:AB","@font-face{font-family:Roboto;font-weight:100 900;src:url(%s)}@font-face{font-family:AB"%b('roboto.woff2'),1)
open('index.html','w').write(s);print(len(s))
