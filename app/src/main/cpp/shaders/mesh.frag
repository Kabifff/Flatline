#version 450
layout(location=0) in vec3 N; layout(location=1) in vec3 W; layout(location=2) flat in float id; layout(location=0) out vec4 o;
void main(){ vec3 n=normalize(N), c=mix(vec3(.98,.7,.08),vec3(.2,.5,.9),fract(id*.618)), s=vec3(.02);
  for(int i=0;i<8;i++){ float a=float(i)*.785; vec3 l=vec3(cos(a)*8.,4.,sin(a)*8.)-W; float d=length(l); l/=d; vec3 h=normalize(l+normalize(-W));
    s+=(c*max(dot(n,l),0.)+pow(max(dot(n,h),0.),48.))*9./(d*d+4.); } o=vec4(s/(1.+s),1); }
