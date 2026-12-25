#version 450
// Pixel-heavy pass: ray-marched fractal with soft shadows and ambient occlusion. Same scene as the OpenGL test.
layout(location=0) in vec2 uv; layout(location=0) out vec4 o;
layout(push_constant) uniform P { mat4 vp; float t; float aspect; };
float map(vec3 p){ float s=1.; vec3 q=p; for(int i=0;i<7;i++){ q=mod(q-1.,2.)-1.; float k=1.25/max(dot(q,q),.2); q*=k; s*=k; } return .25*abs(q.y)/s+.0006; }
void main(){
  vec2 p=vec2(uv.x*2.-1.,1.-uv.y*2.)*vec2(aspect,1.); float a=t*.05;
  vec3 ro=vec3(sin(a)*2.,.6+.2*sin(a*2.),cos(a)*2.+t*.1), rd=normalize(vec3(p,1.6));
  rd.xz=mat2(cos(a),sin(a),-sin(a),cos(a))*rd.xz; float d=.01,h=0.; int n=0;
  for(;n<72;n++){ h=map(ro+rd*d); if(h<.001*d||d>12.) break; d+=h; }
  vec3 c=vec3(.01,.015,.03);
  if(d<12.){ vec3 x=ro+rd*d; vec2 e=vec2(.0015*d,0);
    vec3 g=normalize(vec3(map(x+e.xyy)-map(x-e.xyy),map(x+e.yxy)-map(x-e.yxy),map(x+e.yyx)-map(x-e.yyx)));
    vec3 l=normalize(vec3(.6,.8,-.4)); float sh=1.,k=.02;
    for(int i=0;i<20;i++){ float m=map(x+l*k); sh=min(sh,12.*m/k); k+=clamp(m,.01,.2); }
    c=(vec3(.98,.75,.45)*max(dot(g,l),0.)*clamp(sh,0.,1.)+vec3(.1,.16,.28))*(1.-float(n)/72.)*exp(-d*.15); }
  o=vec4(sqrt(c),1);
}
