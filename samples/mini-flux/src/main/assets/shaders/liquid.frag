#version 300 es
precision highp float;
in vec3 position;
in vec3 normal;
uniform highp sampler2D rear;
uniform float time;
out vec4 frag;
float sat(float a){return clamp(a,0.,1.);}
float box(vec3 r, vec3 dir, vec3 axis, vec2 wh,float spread){
  dir=normalize(dir);
  vec3 s=normalize(cross(axis,dir)),u=cross(dir,s);
  float d=dot(dir,r);
  vec2 p=abs(vec2(dot(r,u),dot(r,s)))/max(.001,d)-wh;
  float dist=length(max(p,vec2(0.)))+min(0.,max(p.x,p.y));
  return (1.-smoothstep(-spread,spread,dist))*smoothstep(.0,.28,d);
}
void main(){
  vec3 v=normalize(vec3(0.,0.,360.)-position);
  vec3 n=normalize(normal);
  float nd=sat(dot(n,v));
  vec3 r=reflect(-v,n);
  vec3 p=position*.003;
  float encoded=1.-2.*texelFetch(rear,ivec2(gl_FragCoord.xy),0).r;
  float farZ=89.*encoded/(1.+89.*encoded/360.);
  float thickness=max(position.z-farZ,0.);
  float transmission=exp(-.155*thickness);
  vec3 key=vec3(-.51+.12*sin(time*.5),-.85,.26)-p;
  vec3 strip=vec3(.9,.14,-.26)-p;
  vec3 back=vec3(-.16,.96,-.72)-p;
  float fres=.029+.971*pow(1.-nd,4.85);
  float thin=pow(1.-nd*nd,1.7);
  float keyDiffuse=sat(dot(n,normalize(key)));
  float scatter=sat(dot(n,normalize(back)));
  float shine=box(r,key,vec3(1.,-.34,.12),vec2(.34,.107),.105);
  float wash=box(r,key,vec3(1.,-.34,.12),vec2(.47,.18),.46);
  float side=box(r,strip,vec3(.08,1.,.13),vec2(.46,.04),.095);
  float kicker=box(r,back,vec3(1.,.13,.25),vec2(.46,.047),.14);
  float halo=pow(sat(dot(r,normalize(vec3(-.42,-.84,-.57)-p))),4.5);
  float sliver=box(r,vec3(-1.,.13,-.28)-p,vec3(.13,1.,.55),vec2(.39,.025),.035);
  float ridge=sat(.35+.7*n.y+.32*n.x);
  vec3 col=vec3(.0051,.00009,.00038)+vec3(.071,.0002,.0007)*pow(keyDiffuse,3.);
  col+=vec3(.68,.00053,.0018)*pow(scatter,2.1)*(.17+thin);
  col+=vec3(.87,.0015,.006)*thin*(.09+ridge*.81);
  col+=vec3(.39,.0006,.003)*transmission*(.18+ridge);
  col+=vec3(.07,.0005,.002)*pow(sat(-n.x),4.);
  col*=.84+.16*sin(.12*position.x+.088*position.y+.032*position.z+time*.41);
  col+=vec3(1.,.89,.83)*(fres+.015)*(shine*68.+side*2.2+sliver*12.0+kicker*3.4);
  col+=vec3(1.,.185,.19)*(.37*wash+(.43+fres*5.26)*halo);
  col+=vec3(.95,.77,.66)*pow(sat(dot(r,normalize(vec3(-.48,-.31,-.88)-p))),10.)*(.33+3.6*fres);
  col+=fres*vec3(.05,.015,.022)*(.49+.45*n.x);
  col+=vec3(.16,.072,.065)*exp(-1.2*thickness)*(1.-thin);
  col=1.-exp(-col*1.3);
  col=pow(col,vec3(.4545));
  float grain=fract(52.982*fract(dot(gl_FragCoord.xy,vec2(.06711,.00584))));
  col+=(grain-.5)*(.104+.138*col.r);
  frag=vec4(col,1.);
}
