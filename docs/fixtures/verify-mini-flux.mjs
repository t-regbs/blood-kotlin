import assert from "node:assert/strict"
import { readFileSync } from "node:fs"

const fixture = JSON.parse(readFileSync(new URL("mini-flux-v1.json", import.meta.url), "utf8"))

function componentIndex(count) {
  const parent = Int32Array.from({ length: count }, (_, i) => i)
  function root(i) {
    while (parent[i] !== i) {
      parent[i] = parent[parent[i]]
      i = parent[i]
    }
    return i
  }
  return {
    join(a, b) {
      parent[root(a)] = root(b)
    },
    sizes() {
      const sizes = new Map()
      for (let i = 0; i < count; i++) {
        const id = root(i)
        sizes.set(id, (sizes.get(id) ?? 0) + 1)
      }
      return [...sizes.values()].sort((a, b) => b - a)
    }
  }
}

function referenceRun(scenario) {
    const {sqrt,floor,ceil,cos,sin,PI,min,max,abs,exp}=Math
    const clamp=(x,a,b)=>max(a,min(b,x))
    let seed=fixture.seed
    function random(){seed=(Math.imul(seed,1664525)+1013904223)>>>0; return seed/4294967296}
    const signed=()=>random()*2-1
    const rng=fixture.neighborRadius, spacing=3.58, gridW=28, gridH=20, slice=gridW*gridH
    const cells=new Int32Array(slice*15), offsets=[]
    for(let z=-1;z<=1;z++)for(let y=-1;y<=1;y++)for(let x=-1;x<=1;x++)offsets.push(z*slice+y*gridW+x)
    const N=1800
    const make=()=>new Float32Array(N)
    const x=make(),y=make(),z=make(),vx=make(),vy=make(),vz=make(),density=make(),near=make(),ox=make(),oy=make(),oz=make()
    const tag=make(), nx=make(), ny=make(), nz=make(), next=new Int32Array(N),slot=new Int32Array(N)
    const group=new Uint8Array(N)
    const links=N*40, aPair=new Uint16Array(links), bPair=new Uint16Array(links), qPair=new Float32Array(links)
    let count=0,body=0,t=0,bounce=0,action=-1, duration=1.3
    const hand={down:false,id:null,x:0,y:0,vx:0,vy:0,start:0,travel:0}
    const center=new Float32Array(3)
    function spine(s,time){
      const c=s-.5, phase=.85*time
      center[0]=c*(108+23*cos(phase*1.3))+6*sin(s*6+phase)-4*cos(phase*1.7+s*4)
      center[1]=-20*c+16.2*sin(2*PI*s-.48+phase)+7.7*cos(4*PI*s+.1-phase*1.15)+6.3*sin(.83*time-3*s)
      center[2]=8*sin(6.4*s+phase*.84)+2.4*cos(1.5*time+9*s)
      return center
    }
    function add(X,Y,Z,S,G){
      if(count===N)throw Error("Particle overflow")
      const i=count++
      x[i]=X;y[i]=Y;z[i]=Z;tag[i]=S;group[i]=G
      vx[i]=.025*signed();vy[i]=.025*signed();vz[i]=.025*signed()
    }
    function seedDrop(){
      count=0
      for(let k=0;k<=32;k++){
        const s=k/32, p=spine(s,0)
        const R=(3+16.4*exp(-((s-.223)**2)/.026)+11*exp(-((s-.786)**2)/.022)+6.7*exp(-((s-.961)**2)/.0025))*min(1,sqrt((k+.3)/3),sqrt((32.35-k)/2))
        for(let j=-6;j<=6;j++)for(let l=-6;l<=6;l++){
          const u=(j+.5*(k%2)+signed()*.15)*spacing, v=(l+.5*(j%2)+signed()*.15)*spacing
          if(u*u+v*v*1.16<R*R)add(p[0]+signed()*.5,p[1]+u,p[2]+v,s,0)
        }
      }
      body=count
      for(let j=0;j<9;j++){
        const a=j*2.4+.28,ct=1+Math.floor(random()**2*9)
        for(let k=0;k<ct;k++){
          const r=k?2.55:.1
          add(66*cos(a)+r*cos(k*2.4),34*sin(a)-3+r*sin(k*2.4),11*sin(a*2.1)+signed()*1.8,a,1)
        }
      }
    }
    seedDrop()
    function burst(X,Y){
      bounce=1
      for(let i=0;i<count;i++){
        const dx=x[i]-X,dy=y[i]-Y,dz=z[i]*.44,r=sqrt(dx*dx+dy*dy+dz*dz+.25)
        const kick=(1.25+.85*(1+cos(6*Math.atan2(dy,dx)+1.4))+.07*random())*exp(-r*r/1530)/r
        vx[i]+=(dx-.27*dy)*kick
        vy[i]+=(dy+.27*dx)*kick
        vz[i]+=dz*kick
        if(i%13===7&&r<45){vx[i]+=signed()*3.85;vy[i]+=signed()*3.85}
      }
    }
    const dots=[]
    for(let i=0;i<217;i++){
      const a=random()*2*PI,rad=.52+random()*.67
      dots.push({a,rad,x:0,y:0,z:0,vx:0,vy:0,vz:0,r:i<15 ? .68+1.25*random()**2:.075+.32*random()**3,phase:random()*6.28,speed:(.073+random()*.12)*(i%3?-1:1)})
    }
    function driftMist(init,held,hx,hy){
      for(const d of dots){
        const a=d.a+t*d.speed, b=d.phase+t*.56
        const X=71*d.rad*cos(a)+3.9*sin(b),Y=42*d.rad*sin(a)-5*cos(1.3*b),Z=17*sin(b+d.a)
        if(init){d.x=X;d.y=Y;d.z=Z}
        let dx=d.x-hx,dy=d.y-hy,d2=dx*dx+dy*dy
        const k=held&&d2<950 ? .003:0
        d.vx=.943*d.vx+.0027*(X-d.x)-dx*k
        d.vy=.943*d.vy+.0027*(Y-d.y)-dy*k
        d.vz=.943*d.vz+.0027*(Z-d.z)
        if(bounce===1){const impulse=2.3/(1+sqrt(d2));d.vx+=dx*impulse;d.vy+=dy*impulse}
        d.x+=d.vx;d.y+=d.vy;d.z+=d.vz
      }
    }
    driftMist(true,false,0,0)
    const targets=new Float32Array(33*3),grip=make()
    let startX=0,startY=0
    function grab(X,Y){
      let best=Infinity, pick=0
      for(let i=0;i<body;i++){
        const q=(X-x[i])**2+(Y-y[i])**2+.42*(15-z[i])**2
        if(q<best){best=q;pick=i}
      }
      startX=x[pick];startY=y[pick]
      for(let i=0;i<count;i++)grip[i]=exp(-((x[i]-startX)**2+(y[i]-startY)**2+(z[i]-z[pick])**2)/37)
    }
    function tick(){
      t+=1/fixture.hz
      let hx=hand.x,hy=hand.y,held=hand.down
      if(action>=0){
        const u=(t-action)/duration
        if(t-action<.019){
          grab(...fixture.replay.pick)
          assert.deepEqual([startX, startY], fixture.replay.pickedXY)
        }
        if(u>=1) action=-1
        else{
          const a=u*u*(3-2*u)
          const {target, controlAmplitude} = fixture.replay
          hx = startX + (target[0]-startX)*a + controlAmplitude[0]*sin(a*PI)
          hy = startY + (target[1]-startY)*a + controlAmplitude[1]*sin(PI*a)
          held=true
        }
      }
      hand.vx*=.79;hand.vy*=.79
      driftMist(false,held,hx,hy)
      bounce*=.954
      cells.fill(-1);density.fill(0);near.fill(0);nx.fill(0);ny.fill(0);nz.fill(0)
      for(let j=0;j<=32;j++)targets.set(spine(j/32,t),3*j)
      const guide=(held ? .00134:.00165)*(1-.8*bounce)
      for(let i=0;i<count;i++){
        const s=tag[i], b=(s*32|0)*3
        let X,Y,Z,k
        if(!group[i]){
          X=targets[b];Y=targets[b+1];Z=targets[b+2]
          k=guide
        }else{
          const a=s+t*.146
          X=65*cos(a)+3.6*cos(s*2+t);Y=36*sin(a)+3.1*cos(s-t);Z=14*sin(2*a-.41*t)
          k=.00135
        }
        const dx=hx-x[i],dy=hy-y[i],d2=dx*dx+dy*dy
        const f=held ? .084*grip[i]+.003/(1+d2/250)**2:0
        const drag=held ? .973:.978
        vx[i]=vx[i]*drag+(X-x[i])*k+(dx+hand.vx*2.2)*f+.0024*sin(.157*y[i]+t)
        vy[i]=vy[i]*drag+(Y-y[i])*k+(dy+hand.vy*2.2)*f+.0026*cos(.106*x[i]-.72*t)
        vz[i]=vz[i]*drag+(Z-z[i])*k*1.38-z[i]*f*.4
        ox[i]=x[i];oy[i]=y[i];oz[i]=z[i]
        x[i]+=clamp(vx[i],-3,3);y[i]+=clamp(vy[i],-3,3);z[i]+=clamp(vz[i],-2,2)
        const id=slot[i]=((x[i]+106)/rng|0)+gridW*((y[i]+76)/rng|0)+slice*((z[i]+54)/rng|0)
        next[i]=cells[id];cells[id]=i
      }
      let pairs=0
      for(let i=0;i<count;i++){
        const id=slot[i]
        for(let o=0;o<27;o++){
          for(let j=cells[id+offsets[o]];j>i;j=next[j]){
            const dx=x[i]-x[j],dy=y[i]-y[j],dz=z[i]-z[j], r2=dx*dx+dy*dy+dz*dz
            if(r2>=rng*rng)continue
            if(pairs>=links)throw Error("Pair overflow")
            const q=1-sqrt(r2)/rng, d=q*q
            density[i]+=d;density[j]+=d;near[i]+=d*q;near[j]+=d*q
            aPair[pairs]=i;bPair[pairs]=j;qPair[pairs++]=q
          }
        }
      }
      for(let m=0;m<pairs;m++){
        const i=aPair[m],j=bPair[m],q=qPair[m]
        const p=.067*(density[i]+density[j]-7.4)+.197*q*(near[i]+near[j])
        const push=clamp(p*q,-.13,.34)/max(.01,rng*(1-q))
        const mu=.033*q*(1-.67*bounce)
        const dx=(x[i]-x[j])*push+(vx[j]-vx[i])*mu
        const dy=(y[i]-y[j])*push+(vy[j]-vy[i])*mu
        const dz=(z[i]-z[j])*push+(vz[j]-vz[i])*mu
        nx[i]+=dx;nx[j]-=dx;ny[i]+=dy;ny[j]-=dy;nz[i]+=dz;nz[j]-=dz
      }
      for(let i=0;i<count;i++){
        x[i]=clamp(x[i]+nx[i],-86,86);y[i]=clamp(y[i]+ny[i],-51,51);z[i]=clamp(z[i]+nz[i],-29,29)
        vx[i]=(x[i]-ox[i])*(abs(x[i])>=85.99?-.48:1)
        vy[i]=(y[i]-oy[i])*(abs(y[i])>=50.99?-.46:1)
        vz[i]=(z[i]-oz[i])*(abs(z[i])>=28.99?-.4:1)
      }
    }
    for(let i=0;i<fixture.warmupTicks;i++)tick()
    const unit=1.39, U=144,V=94,D=58,S=U*V,total=S*D, level=4.12
    const field=new Float32Array(total), ids=new Int32Array(total)
    const low=new Int32Array(D*V),high=new Int32Array(D*V)
    const mesh=new Float32Array(6*160000),tri=new Uint32Array(960000)
    const corner=new Int32Array([0,1,U,U+1,S,S+1,S+U,S+U+1])
    const values=new Float32Array(8), edgeA=[], edgeB=[]
    const masks=new Int32Array(256)
    for(let j=0;j<8;j++)for(let m=1;m<=4;m*=2)if(!(j&m)){
      edgeA.push(j);edgeB.push(j+m)
    }
    for(let s=0;s<256;s++)for(let k=0;k<12;k++)if(((s>>edgeA[k])^(s>>edgeB[k]))&1)masks[s]|=1<<k
    let vertices=0,indices=0
    function quad(a,b,c,d){
      tri[indices++]=a;tri[indices++]=b;tri[indices++]=c
      tri[indices++]=a;tri[indices++]=c;tri[indices++]=d
    }
    function splat(cx,cy,cz,R,amp){
      const ir=1/(R*R)
      for(let k=max(1,ceil(cz-R));k<=min(D-2,cz+R);k++){
        const kk=1-(k-cz)*(k-cz)*ir
        for(let j=max(1,ceil(cy-R));j<=min(V-2,cy+R);j++){
          const f=kk-(j-cy)*(j-cy)*ir
          if(f<=0)continue
          const span=sqrt(f)*R,row=k*V+j
          const start=max(1,ceil(cx-span)), end=min(U-2,floor(cx+span))
          if(low[row]>start)low[row]=start
          if(high[row]<end)high[row]=end
          for(let i=start, index=row*U+i;i<=end;i++,index++){
            const q=f-(i-cx)*(i-cx)*ir
            field[index]+=q*q*q*amp
          }
        }
      }
    }
    function surface(){
      vertices=indices=0
      field.fill(0);low.fill(U);high.fill(-1)
      for(let i=0;i<count;i++){
        if(density[i]<.215)continue
        const d=min(1,density[i]/1.58), e=1-d
        const X=x[i]/unit+U*.5,Y=y[i]/unit+V*.5,Z=z[i]/unit+D*.5
        splat(X,Y,Z,(8.99-3.58*e*e)/unit,1+6.24*e**2.65)
      }
      for(let k=1;k<D-2;k++)for(let j=1;j<V-2;j++){
        const row=k*V+j, left=max(1,min(low[row],low[row+1],low[row+V],low[row+V+1])-1),right=min(U-3,max(high[row],high[row+1],high[row+V],high[row+V+1]))
        for(let i=left, p=row*U+i;i<=right;i++,p++){
          let mask=0
          for(let h=0;h<8;h++){const v=field[p+corner[h]]-level;values[h]=v;if(v>0)mask|=1<<h}
          if(!mask||mask===255)continue
          const bits=masks[mask]
          let a=0,b=0,c=0,n=0
          for(let l=0;l<12;l++)if(bits&(1<<l)){
            const m=edgeA[l],h=edgeB[l],q=values[m]/(values[m]-values[h]),axis=h-m
            a+=(m&1)+(axis===1?q:0)
            b+=((m>>1)&1)+(axis===2?q:0)
            c+=((m>>2)&1)+(axis===4?q:0)
            n++
          }
          a/=n;b/=n;c/=n
          let xx=0,yy=0,zz=0
          for(let m=0;m<8;m++){
            const q=p+corner[m],w=(m&1?a:1-a)*(m&2?b:1-b)*(m&4?c:1-c)
            xx+=(field[q-1]-field[q+1])*w
            yy+=(field[q-U]-field[q+U])*w
            zz+=(field[q-S]-field[q+S])*w
          }
          const id=vertices++, m=id*6
          ids[p]=id
          mesh[m]=(i+a-U*.5)*unit;mesh[m+1]=(j+b-V*.5)*unit;mesh[m+2]=(k+c-D*.5)*unit
          mesh[m+3]=xx;mesh[m+4]=yy;mesh[m+5]=zz
          if((mask&1)!==((mask>>1)&1))quad(id,ids[p-U],ids[p-U-S],ids[p-S])
          if((mask&1)!==((mask>>2)&1))quad(id,ids[p-1],ids[p-1-S],ids[p-S])
          if((mask&1)!==((mask>>4)&1))quad(id,ids[p-1],ids[p-1-U],ids[p-U])
        }
      }
    }
    function tap(X,Y){
      let r=Infinity,ax=0,ay=0
      for(let i=0;i<body;i++){
        const q=(x[i]-X)**2+(y[i]-Y)**2
        if(q<r){ax=x[i];ay=y[i];r=q}
      }
      burst(ax,ay)
    }

    assert.equal(seed, fixture.rngAfterWarmup)
    assert.equal(body, fixture.bodyParticles)
    assert.equal(count, fixture.particles)
    assert.equal(dots.length, fixture.mistBeads)
    if (scenario === "splash") {
      tap(...fixture.replay.splash)
    } else {
      duration = scenario === "pull" ? fixture.replay.pullSeconds : fixture.replay.flickSeconds
      action = t
    }

    function bodyComponents() {
      const particles = componentIndex(body)
      for (let i = 0; i < body; i++) {
        for (let j = i + 1; j < body; j++) {
          const d2 = (x[i]-x[j])**2 + (y[i]-y[j])**2 + (z[i]-z[j])**2
          if (d2 < rng * rng) particles.join(i, j)
        }
      }
      return particles.sizes()
    }

    function largeMeshCount() {
      surface()
      assert.ok(vertices <= mesh.length / 6 && indices <= tri.length && indices % 3 === 0)
      const rendered = componentIndex(vertices)
      for (let i = 0; i < indices; i += 3) {
        const a = tri[i], b = tri[i+1], c = tri[i+2]
        assert.ok(a < vertices && b < vertices && c < vertices)
        rendered.join(a, b)
        rendered.join(a, c)
      }
      return rendered.sizes().filter(size => size >= 150).length
    }

    function summarize(tickNumber, groups) {
      const round = n => Math.round(n * 1000) / 1000
      const axes = [x, y, z].map(axis => axis.subarray(0, body))
      const centroid = axes.map(axis => round(axis.reduce((a, b) => a + b, 0) / body))
      const bounds = axes.flatMap(axis => [round(min(...axis)), round(max(...axis))])
      return { tick: tickNumber, groups, centroid, bounds, surface: [vertices, indices] }
    }

    const samples = []
    const transitions = { body: [], mesh: [] }
    const checkpoints = new Set([0, 12, 24, 36, 42, 48, 60, 78, 90, 120, 150])
    let lastGroups, lastCount
    for (let step = 0; step <= 150; step++) {
      if (step > 0) tick()
      const groups = bodyComponents()
      const count = largeMeshCount()
      if (groups.join() !== lastGroups) {
        transitions.body.push([step, ...groups])
        lastGroups = groups.join()
      }
      if (count !== lastCount) {
        transitions.mesh.push([step, count])
        lastCount = count
      }
      if (checkpoints.has(step)) samples.push(summarize(step, groups))
    }
    return { samples, transitions }
}

for (const scenario of ["pull", "flick", "splash"]) {
  const { samples, transitions } = referenceRun(scenario)
  assert.deepEqual(samples, fixture.checkpoints[scenario])
  assert.deepEqual(transitions, fixture.transitions[scenario])
  console.log(scenario, samples.length, "checkpoints and all transitions matched")
}
