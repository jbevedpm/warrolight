import numpy as np,wave
R=48000;D=20;n=R*D;m=np.zeros(n);w=np.zeros(n);rng=np.random.default_rng(3)
def add(b,t,x,g=1):
    i=int(t*R);x=x[:max(0,n-i)];b[i:i+len(x)]+=x*g
T=lambda d:np.arange(int(d*R))/R
def kick(d=.35,f=46):
    t=T(d);return np.sin(2*np.pi*(f*t+ (120/38)*(1-np.exp(-38*t))))*np.exp(-t*9)
def noise(d,k,hp=True):
    x=rng.standard_normal(int(d*R));
    if hp:x=np.diff(x,prepend=0)
    return x*np.exp(-T(d)*k)
def tap():
    t=T(.12);return (np.sin(2*np.pi*1750*t)+.5*np.sin(2*np.pi*2620*t))*np.exp(-t*55)
def pluck(f,d=1.2):
    t=T(d);return sum(np.sin(2*np.pi*f*k*t)*np.exp(-t*(3+2.2*k))/k for k in range(1,6))
hz=lambda k:440*2**((k-69)/12)
# lights come on, one by one
for i in range(18): add(w,.25+i*.06,pluck(hz([57,60,64,67,69,72][i%6]+12*(i//6)),.7),.05+.004*i)
t=T(4.9);pad=sum(np.sin(2*np.pi*hz(k)*t+k) for k in(45,52,57,60));add(w,0,pad*np.clip(t/3,0,1)*np.clip((4.9-t)/.3,0,1),.035)
beats=[b*.5 for b in range(10,28)]+[b*.5 for b in range(29,35)]
for b in beats: add(m,b,kick(),.62)
for b in beats:
    add(m,b+.25,noise(.09,55),.05)
    add(m,b+.125,noise(.04,90),.018);add(m,b+.375,noise(.04,90),.018)
for b in np.arange(5.5,17,1):
    if not 13.4<b<14.4: add(m,b,noise(.22,20,False),.06)
ch=[(5,45,(57,60,64)),(7,41,(57,60,65)),(9,48,(55,60,64)),(11,43,(55,59,62)),(14.5,45,(57,60,64)),(16,41,(57,60,65))]
env=np.ones(n)
for b in beats:
    i=int(b*R);k=int(.28*R);env[i:i+k]=np.minimum(env[i:i+k],np.linspace(.12,1,k)**1.4)
for s,r,c in ch:
    d=1.5 if s>=14 else 2;t=T(d);f=np.clip(t/.02,0,1)*np.clip((d-t)/.04,0,1)
    add(w,s,sum(np.sin(2*np.pi*hz(r-12+0)*k*t)/k**1.5 for k in(1,2,3))*f,.2)
    add(w,s,sum(np.sin(2*np.pi*hz(k)*t)+.4*np.sin(4*np.pi*hz(k)*t*1.003) for k in c)*f,.045)
    for j in range(int(d*4)): add(w,s+j*.25,pluck(hz(c[(j*2)%3]+12),.5),.05)
w*=env
for x in(4,6.5,7.25,8,12.5,13,13.5,15.5,16,16.5): add(m,x,tap(),.22)
for x,g in((12.5,.35),(13,.45),(13.5,.6)):
    t=T(1.1);add(m,x,np.sin(2*np.pi*(38*t+60/6*(1-np.exp(-6*t))))*np.exp(-t*3.2),g);add(m,x,noise(.8,6,False),.05*g*3)
t=T(.6);add(m,13.58,rng.standard_normal(len(t))*(t/.6)**2.5,.12)
add(m,14.18,kick(1.4,36)*1.0,.7);add(m,14.18,noise(1.5,3),.09)
t=T(.6);add(m,16.95,rng.standard_normal(len(t))*(t/.6)**2.5,.09)
add(m,17.55,kick(1.2,38),.6)
for i,k in enumerate((57,64,69,72,76,81)): add(m,17.6+i*.13,pluck(hz(k),2.2),.13)
x=np.tanh((m+w)*1.15);x*=.84/abs(x).max();x[-R//2:]*=np.linspace(1,0,R//2)
d=int(.011*R);l=x+.12*np.roll(w,d);r=x+.12*np.roll(w,2*d);o=np.stack([l,r],1);o*=.86/abs(o).max()
f=wave.open('a.wav','wb');f.setnchannels(2);f.setsampwidth(2);f.setframerate(R);f.writeframes((o*32767).astype('<i2').tobytes())
