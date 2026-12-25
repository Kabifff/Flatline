#version 450
layout(location=0) in vec3 p; layout(location=1) in vec3 n;
layout(push_constant) uniform P { mat4 vp; float t; float aspect; };
layout(location=0) out vec3 N; layout(location=1) out vec3 W; layout(location=2) flat out float id;
void main(){ float i=float(gl_InstanceIndex), a=i*2.39996+t*.1, r=1.5+sqrt(i)*.45, s=t+i; id=i;
  mat3 R=mat3(cos(s),sin(s),0,-sin(s),cos(s),0,0,0,1)*mat3(1,0,0,0,cos(s*.7),sin(s*.7),0,-sin(s*.7),cos(s*.7));
  W=R*p*.28+vec3(cos(a)*r,sin(i*.7+t)*1.6,sin(a)*r); N=R*n; gl_Position=vp*vec4(W,1); }
