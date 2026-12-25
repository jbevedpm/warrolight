const g=require("../../../server/setups/geometries/joyahdtotems.js").stripes;let P=[];
g.forEach((s,k)=>{for(let i=0;i<s.leds;i+=2)P.push([s.x[i],s.y[i],s.z[i],k])});
const mm=j=>[Math.min(...P.map(p=>p[j])),Math.max(...P.map(p=>p[j]))];const[a,b,c]=[mm(0),mm(1),mm(2)];console.error(a,b,c,P.length);
const S=(a[1]-a[0])/2;P=P.map(p=>[(p[0]-(a[0]+a[1])/2)/S,(p[1]-(b[0]+b[1])/2)/S,(p[2]-(c[0]+c[1])/2)/S,p[3]]);
const o=P.map((p,i)=>[Math.hypot(p[0],p[1],p[2]),i]).sort((x,y)=>x[0]-y[0]);o.forEach(([,i],r)=>P[i].push(r/(P.length-1)));
console.log(JSON.stringify(P.map(p=>p.map(v=>+v.toFixed(3)))));
