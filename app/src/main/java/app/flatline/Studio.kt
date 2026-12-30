package app.flatline

internal val scenes = listOf("Classic","Neon Metropolis","Event Horizon","Crystal Caverns",
    "Orbital Decay","Synthwave Highway","Solar Storm","Last Forest","Infinity Machine")

// Original analytic backgrounds. Reuse the existing scene geometry, fences and presentation.
internal fun studioShader(index: Int) = """#version 300 es
precision highp float;
in vec2 uv; out vec4 o; uniform vec2 res; uniform float t;
float rand2(vec2 a){return fract(sin(dot(a,vec2(13.71,71.91)))*43758.5453);}
mat2 spin(float a){return mat2(cos(a),sin(a),-sin(a),cos(a));}
void main(){
 vec2 p=(uv-.5)*vec2(res.x/res.y,1.);
 vec3 c=vec3(.012,.008,.045), ice=vec3(.06,.88,1.), pink=vec3(1.,.04,.38);
 float r=max(.001,length(p)), a=atan(p.y,p.x+.00001);
#if SCENE == 1
 float y=abs(p.y+.19);
 float x=p.x+(p.y<-.19?.005*sin(500.*y+t*4.):0.);
 float h=.08+.45*rand2(vec2(floor(x*19.),7.));
 c+=pink*.34*exp(-4.*y);
 if(y<h)c=ice*step(.62,rand2(floor(vec2(x*114.,y*85.))))*step(.32,fract(x*114.))*step(.38,fract(y*85.));
 c+=pink*exp(-120.*abs(y-.028))*step(.78,fract(x*9.-t));
 c+=ice*.16*step(.97,fract(144.*p.x+26.*p.y))*step(.75,fract(8.*p.y+t*6.));
#elif SCENE == 2
 for(int i=0;i<32;i++){
   float z=float(i)*.012-.19;
   vec2 q=spin(.36)*p;
   float d=length(vec3(q,z));
   float cloud=sin(13.*a+4./max(d,.03)-t);
   c+=vec3(1.,.44,.15)*(.035+.018*cloud)*exp(-55.*abs(q.y+.018/(d+.03)-.055)-9.*abs(d-.28));
 }
 c*=smoothstep(.107,.12,r);
 c+=ice*.4*exp(-180.*abs(r-.12));
#elif SCENE == 3
 for(int i=1;i<=9;i++){
   vec2 q=spin(float(i)*.67+t*.05)*p;
   q=abs(fract(q*3.+.15*sin(t*.3+float(i)))-.5);
   float d=abs(q.x*.8+q.y-.38);
   c=mix(c,mix(ice,pink,q.x*2.),.24*exp(-14.*d));
   p+=q*.023;
 }
#elif SCENE == 4
 c+=ice*.55*exp(-40.*abs(r-.25));
 for(int i=1;i<=64;i++){
   float k=float(i), b=k*2.4+t*(.2+fract(k*.618));
   vec2 q=spin(k*.04)*vec2(cos(b),.4*sin(b))*(.08+.42*fract(k*.76-t*.02));
   c+=mix(ice,pink,fract(k*.45))*.000025/(.00002+dot(q-p,q-p));
 }
#elif SCENE == 5
 float z=1./max(.002,abs(p.y));
 vec2 q=vec2(p.x*z,z+t*8.);
 c+=pink*.55*exp(-6.*abs(p.y));
 if(p.y<0.)c+=ice*(.6*exp(-12.*abs(abs(q.x)-1.3))+.25*step(.93,fract(q.y*.3)));
 else c+=pink*step(length(p-vec2(0,.18)),.134)*step(.17,fract(p.y*55.));
 c+=ice*.35*exp(-80.*abs(p.y-abs(p.x)*(.24+.09*sin(23.*p.x+t))));
#elif SCENE == 6
 for(int i=1;i<=24;i++){
   float k=float(i), b=a+.09*sin(k+t+r*6.);
   float d=.21+.043*sin(11.*b+k+t)+.06*sin(4.*b-t+k);
   c+=vec3(1.,.23,.025)*.14*exp(-85.*abs(r-d));
 }
 c+=vec3(1.,.72,.09)*exp(-11.*abs(r-.21));
#elif SCENE == 7
 c+=vec3(.5,.87,.55)*exp(-3.*length(p-vec2(.3,.24)));
 for(int i=1;i<=8;i++){
   float k=float(i),x=p.x*6.+k*.71+t*.04*k;
   float y=p.y+.04*k-.26*rand2(vec2(floor(x),k));
   float width=(.19-y)*.56+.055*fract(y*16.);
   if(abs(fract(x)-.5)<width)c=vec3(.02,.44,.31)*(1.-k*.11);
 }
#else
 vec2 q=p;
 for(int i=1;i<=16;i++){
    q=spin(.64+.1*sin(.18*t))*abs(q)*1.31-vec2(.42,.27);
    c+=mix(ice,pink,float(i)/16.)*.09*exp(-36.*abs(length(q)-.29));
 }
#endif
 o=vec4(c,1.);
}""".replace("precision highp", "#define SCENE $index\nprecision highp")
