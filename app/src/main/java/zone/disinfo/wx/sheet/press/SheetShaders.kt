package zone.disinfo.wx.sheet.press

/**
 * The press for sheets as OpenGL ES 3 programs. They are those of the web press (lands/gallery/sheet/press.js in the library, which grew out of live.js), name for name and number for number, so that both can be held
 * against each other: scripts/sheets/proof.js does. Left out is only what printed the old finished picture stroke for stroke beside the living one.
 *
 * Every program looks at the land through `view`: x and y of the upper left corner, then one by the width and one by the height, in units of the land.
 */
internal object SheetShaders {
    private const val HD = """#version 300 es
precision highp float;
precision highp int;
precision highp sampler2D;
float ss(float a,float b,float x){
  x=clamp((x-a)/(b-a),0.,1.);
  return x*x*(3.-2.*x);
}
"""

    /** Chance out of whole numbers, the same on every chip and in [Chance]. */
    private const val CH = """uint mz(uint x){
  x^=x>>15;
  x*=0x2C1B3C6Du;
  x^=x>>12;
  x*=0x297A2D39u;
  return x^(x>>15);
}
float hc(ivec2 c,int s){
  return float(mz(uint(c.x)*0x9E3779B1u+uint(c.y)*0x85EBCA77u+uint(s)*0xC2B2AE3Du)>>8)*5.9604644775390625e-8;
}
float vn(float x){
  float i=floor(x),f=x-i;
  int c=int(i);
  f=f*f*(3.-2.*f);
  return mix(hc(ivec2(c,0),91),hc(ivec2(c+1,0),91),f);
}
"""

    /** The front: a light with other outlines is not mixed, it comes over the page. 1 on its side. `fr`: where the edge stands at y 380, the wind's side, there or not, and how it leans. */
    private const val FR = """uniform vec4 fr;
float fn(vec2 p){
  vec2 i=floor(p),f=p-i;
  f=f*f*(3.-2.*f);
  ivec2 c=ivec2(i);
  return mix(mix(hc(c,51),hc(c+ivec2(1,0),51),f.x),mix(hc(c+ivec2(0,1),51),hc(c+ivec2(1,1),51),f.x),f.y);
}
float off_(vec2 p){
  return (fr.x+fr.w*(p.y-380.)-p.x)*fr.y+52.*(fn(vec2(p.x*.013,p.y*.030))-.5)+16.*(fn(p*vec2(.05,.11))-.5);
}
// a body in depth: far land first, then house and yard, 70 units later for each step. What stands nearest (step 3: tree, line, wash, grass) is never cut through and never half there ; it turns on a beat, as a whole. near: 0 as it stood, 1 the first gust, 2 the storm
uniform float near;
float side(vec2 p,float st){
  if(fr.z<.5)return 0.;
  if(st>2.5)return step(1.5,near);
  float s;
  if(st>.5){
    // on the ground it is one cut outline, long and flat like the shadow of a cloud: never a smear
    float e=off_(p)-70.*st+130.*(fn(vec2(p.x*.0065,p.y*.052)+7.)-.5)+26.*(fn(p*vec2(.030,.19)+3.)-.5);
    s=ss(-1.,1.,e);
  } else s=ss(-7.,7.,off_(p));
  return fr.z>1.5?1.-s:s;
}
"""

    private const val NI = """uniform float night;
uniform vec4 nk;
vec3 dark(vec3 c){
  return mix(vec3(1.),pow(max(c,.02),vec3(nk.w-1.))*nk.rgb,night);
}
"""

    /** The mixed land, dot for dot. */
    const val LAND_V = """#version 300 es
uniform vec4 view;
uniform vec2 sheet;
out vec2 uv;
void main(){
  vec2 c=vec2(gl_VertexID&1,gl_VertexID>>1);
  uv=(view.xy+c/view.zw)/sheet;
  gl_Position=vec4(c.x*2.-1.,1.-c.y*2.,0.,1.);
}
"""

    const val LAND_F = HD + """in vec2 uv;
uniform sampler2D plate;
out vec4 o;
void main(){o=vec4(texelFetch(plate,ivec2(gl_FragCoord.xy),0).rgb,1.);}
"""

    /** A sheet of its own, or the whole window if `at` has no width. */
    const val LAY_V = """#version 300 es
uniform vec4 view,at;
uniform vec2 sheet,shear;
out vec2 uv,p;
void main(){
  vec2 c=vec2(gl_VertexID&1,gl_VertexID>>1);
  uv=c;
  p=at.z>0.?at.xy+at.zw*c:view.xy+c/view.zw;
  // a shadow goes round with its light: leaned over about the line on which it begins
  if(at.z>0.)p.x+=(p.y-shear.x)*shear.y;
  gl_Position=vec4((p-view.xy)*view.zw*vec2(2.,-2.)+vec2(-1.,1.),0.,1.);
}
"""

    /** The land of an hour: up to four lights by weight, and over them the light that comes as a front. */
    const val MIX_F = HD + CH + FR + """in vec2 uv,p;
uniform sampler2D l0,l1,l2,l3,l4,glow,steps,open;
uniform vec4 w,nb,nk[5],wa[5],atmo;
uniform float nf,og;
uniform int bare,pair;
uniform vec2 sheet;
out vec4 o;
// wash: a light that is another's plate under a closed sky: so much of its colour goes to one tone
vec3 nite(vec3 c,float g,float n,vec4 k,vec4 a){
  if(a.a>0.)c=mix(c,dot(c,vec3(.299,.587,.114))*a.rgb,a.a);
  return n<=0.?c:mix(c,mix(pow(c,vec3(k.w))*k.rgb,min(vec3(1.),c*vec3(1.08,1.,.86)),g),n);
}
void main(){
  vec2 q=p/sheet;
  // above the drawing its sky goes on, turned over and back again: SheetMix.fold
  if(p.y<0.)q.y=(64.-abs(64.-mod(-p.y,128.)))/sheet.y;
  float g=texture(glow,q).r,st=texture(steps,q).r*3.,s=side(p,st);
  // where the still tree stood and it has turned: the land behind it, printed without it
  // and at the depth of what lies behind it, or its shape would stay in the sky: 253 the sky, 254 the middle, 255 the yard
  bool gone=st>2.5&&near>.5&&fr.z>.5;
  float k_=255.-floor(texture(steps,q).r*255.+.5),who=floor(k_/3.),b_=clamp(2.-(k_-3.*who),0.,2.);
  if(gone)s=side(p,b_);
  vec3 c=vec3(0.);
  // two lands with a different tree each, such as bare and snow. who 0: both trees stand here, 1 only the old one, 2 only the new one, 3 a narrow ring round both, where twigs are too thin for the map. Each side of the edge has its own land without the tree (open: the old one, l3: the new one), so no tree shows before its time or after it
  if(pair==1&&st>2.5&&fr.z>.5){
    float e=side(p,b_);
    if(near>1.5){
      c=nite(texture(l4,q).rgb,g,nf,nk[4],wa[4]);
      if(who==1.||who==3.)c=mix(nite(texture(open,q).rgb,g,nb.x,nk[0],wa[0]),c,e);
    } else{
      c+=w.x*nite(texture(l0,q).rgb,g,nb.x,nk[0],wa[0]);
      if(w.y>0.)c+=w.y*nite(texture(l1,q).rgb,g,nb.y,nk[1],wa[1]);
      if(w.z>0.)c+=w.z*nite(texture(l2,q).rgb,g,nb.z,nk[2],wa[2]);
      if(who>=2.)c=mix(c,nite(texture(l3,q).rgb,g,nf,nk[4],wa[4]),e);
    }
    o=vec4(c,1.);
    return;
  }
  if(gone&&bare==1)c=nite(texture(open,q).rgb,g,nb.x,nk[0],wa[0]);
  else if(gone)s=1.;
  else if(s<1.){
    c+=w.x*nite(texture(l0,q).rgb,g,nb.x,nk[0],wa[0]);
    if(w.y>0.)c+=w.y*nite(texture(l1,q).rgb,g,nb.y,nk[1],wa[1]);
    if(w.z>0.)c+=w.z*nite(texture(l2,q).rgb,g,nb.z,nk[2],wa[2]);
    if(w.w>0.)c+=w.w*nite(texture(l3,q).rgb,g,nb.w,nk[3],wa[3]);
    if(og>0.&&st<2.5)c=mix(c,nite(texture(open,q).rgb,g,nb.x,nk[0],wa[0]),og);
  }
  if(s>0.)c=mix(c,nite(texture(l4,q).rgb,g,nf,nk[4],wa[4]),s);
  if(atmo.a>0.){
    float skyW=st<.5?1.:mix(.55,.18,clamp((st-.5)/2.,0.,1.));
    c=mix(c,atmo.rgb,clamp(atmo.a*skyW,0.,.65));
  }
  o=vec4(c,1.);
}
"""

    /** A sheet laid on the land. Mode 0, a shadow, multiplies; 1 is light in one ink; 2 is company in its own colours. */
    const val LAY_F = HD + CH + FR + NI + """in vec2 uv,p;
uniform sampler2D pic,steps;
uniform int mode,mine;
uniform float a,step_,grow;
uniform vec3 ink;
uniform vec2 sheet;
out vec4 o;
void main(){
  if(texture(steps,p/sheet).r*3.>step_+.5)discard;
  vec4 c=texture(pic,uv);
  float s=mode==2?0.:side(p,texture(steps,p/sheet).r*3.),k=a*(1.-s);
  if(mode==0){
    o=vec4(mix(vec3(1.),ink,c.r*k),1.);
    return;
  }
  if(mode==1){
    k*=c.r;
    o=vec4(ink*k,k);
    return;
  }
  // what grows with an amount, such as lying snow: the alpha says from where on, 1 at once, near 0 only when all is full
  k*=grow>=0.?ss(-.05,.05,c.a-1.+grow)*step(.02,c.a):c.a;
  vec3 z=c.rgb*ink;
  o=vec4(z*dark(z)*k,k);
}
"""

    /** Sun, moon and stars, only on the open sky. */
    const val BODY_V = HD + CH + """uniform vec4 view,body,words[4];
uniform vec2 yy;
uniform float turn;
uniform int kind;
uniform float dot_;
out vec2 q;
out float a;
void main(){
  vec2 c=vec2(gl_VertexID&1,gl_VertexID>>1)*2.-1.,p;
  float R;
  a=1.;
  if(kind==2){
    int i=gl_InstanceID;
    // the sky goes round the pole, a quarter in six hours
    vec2 pole=vec2(206.,120.),q0=vec2(700.*(hc(ivec2(i,1),61)-.5),900.*(hc(ivec2(i,2),61)-.5));
    p=pole+vec2(q0.x*cos(turn)-q0.y*sin(turn),q0.x*sin(turn)+q0.y*cos(turn));
    if(p.y<yy.x||p.y>yy.y)return;
    {
      float z=hc(ivec2(i,3),61);
      R=z<.62?.42:z<.90?.68:1.05;
    }
    a=.45+.55*hc(ivec2(i,4),61);
    for(int j=0;j<4;j++){
      vec2 d=max(max(words[j].xy-p,p-words[j].zw),0.);
      if(length(d)<24.)a=0.;
    }
  } else{
    p=body.xy;
    R=body.z;
  }
  float e=R+dot_;
  q=c*e/R;
  p+=c*e;
  gl_Position=vec4((p-view.xy)*view.zw*vec2(2.,-2.)+vec2(-1.,1.),0.,1.);
}
"""

    const val BODY_F = HD + CH + FR + """in vec2 q;
in float a;
uniform sampler2D steps;
uniform vec4 view,body;
uniform vec2 size,sheet;
uniform vec3 ink;
uniform int kind;
uniform float k,dot_,phase;
out vec4 o;
void main(){
  vec2 p=view.xy+vec2(gl_FragCoord.x,size.y-gl_FragCoord.y)/size/view.zw;
  if(texture(steps,p/sheet).r>.17)discard;
  float R=kind==2?.7:body.z,r=length(q),e=dot_/R,c=clamp((1.-r)/e+.5,0.,1.);
  if(kind==1&&body.w<.99){
    // Exact waxing (phase < 0.5) and waning (phase > 0.5) lunar terminator with faint earthshine
    float ph=phase;
    float x=sqrt(max(0.,1.-q.y*q.y))*(ph<.5?(1.-4.*ph):(4.*ph-3.));
    float lit_=ph<.5?(q.x-x):-(q.x-x);
    float limb=ph>.47&&ph<.53?1.:clamp(lit_/e+.5,0.,1.);
    c*=max(limb,.06*(1.-body.w));
  }
  c*=a*k*(1.-side(p,0.));
  if(c<=0.)discard;
  o=vec4(ink*c,c);
}
"""

    /** What hangs in the wind. `G`: when a gust begins at the edge, its strength, how long it holds, units a second. */
    private const val HANG = HD + CH + """uniform sampler2D hang;
uniform vec4 G[4];
uniform ivec4 Gi;
uniform int pose;
uniform float t,tb,creep,lid,dir,drift,slip;
uniform vec2 sheet;
uniform vec4 words[4];
uniform float footy;
float dim=1.;
uniform vec4 view;
out vec2 vk;
out float cov_;
float cov;
uniform float dot_;
flat out int k;
"""

    private const val WIND = """const float TM=10.;
// how far a place lies from the side the wind comes from
float gx(float x){
  return dir>0.?x:sheet.x-x;
}
vec4 H(int h,int i){
  return texelFetch(hang,ivec2((h&255)*3+i,h>>8),0);
}
float buff(float x,float T){
  return sin(T*3.1-x*.021)+.6*sin(T*5.3-x*.034+1.);
}
// late: what comes back later than it went. A thing answers a rising wind at once and lets go when it likes
float gust(float x,float T,float lag){
  float s=T-lag,w=.27+.04*(sin(s*.7)-sin((TM-lag)*.7));
  for(int i=0;i<4;i++){
    float u=s-G[i].x-(gx(x)+20.)/G[i].w;
    if(u<=0.||u>G[i].z+1.7)continue;
    w+=G[i].y*(ss(0.,.42,u)*(1.-ss(G[i].z,G[i].z+1.7,u))+.24*exp(-u*3.)*sin(u*9.)*(1.-ss(.75,.95,u)));
  }
  return w+.085*w*(buff(x,s)-buff(x,TM-lag));
}
float slow(float x,float T,float lag){
  float s=T-lag,w=.27;
  for(int i=0;i<4;i++){
    float u=s-G[i].x-(gx(x)+20.)/G[i].w;
    if(u>0.&&u<G[i].z+1.7)w+=G[i].y*ss(0.,.42,u)*(1.-ss(G[i].z,G[i].z+1.7,u));
  }
  return w;
}
float back(int h,float x){
  return .25+1.5*hc(ivec2(h,7),2)*hc(ivec2(h,7),2)+x*.0022;
}
// now less then
float ds(float w,float f,float T){
  return sin(w*T+f)-sin(w*TM+f);
}
vec2 rot(vec2 v,float a){
  float c=cos(a),s=sin(a);
  return vec2(v.x*c-v.y*s,v.x*s+v.y*c);
}
// ONE THING THAT HANGS: p turns about its root, its end more than its root (s) ; bend: radians for a whole wind ; beat: units its end is thrown aside, running outward along it
vec2 swing(int h,vec2 p,float s){
  vec4 A=H(h,0),B=H(h,1),C=H(h,2);
  int K=int(A.x);
  float r=hc(ivec2(h,7),1),r2=hc(ivec2(h,7),2);
  if(K==1){
    float w=gust(A.y,t,0.);
    float a=B.x*pow(s,1.25)*(.40*(w-1.)+.055*w*ds(5.+3.*r,r2*6.3,t));
    return A.yz+rot(p-A.yz,a);
  }
  if(K==2){
    float w=gust(A.y+A.w*.5,t,.3);
    return A.yz+rot(p-A.yz,B.x*s*s*(.055*dir*(w-1.)+.006*ds(3.2+r,r2*6.3,t)-C.x*.05*exp(-2.4*max(0.,t-slip))*sin(8.*max(0.,t-slip))));
    // a limb that has lost its load springs up
  }
  if(K==3){
    float x=A.y+A.w*.5,w=max(gust(x,t,.40),slow(x,t,.40+back(h,x)));
    return A.yz+rot(p-A.yz,B.x*pow(s,1.2)*((B.w!=0.?B.w:1.05*hc(ivec2(h,7),4)-.58)*(w-1.)+(r<.3?.09*max(0.,1.-w)*sin(3.4*t+r2*6.):0.)+.10*w*ds(5.5+2.5*r,r2*6.3-2.2*s,t)));
  }
  if(K==4){
    float w=gust(A.y+A.w*.5,tb,.14+.30*s);
    vec2 q=A.yz+rot(p-A.yz,B.w*s*(w-1.)),d=q-A.yz;
    float l=length(d);
    if(l>.5)q+=vec2(-d.y,d.x)/l*C.x*pow(s,.85)*(.35+.65*w)*ds(-11.*(.9+.2*r),4.6*s+r2*3.,tb);
    return q;
  }
  if(K==5){
    float w=gust(200.,tb,.15);
    return p+vec2(1.6,-1.9)*sin(3.14159*s)*(w-1.+.18*w*ds(9.,0.,tb));
  }
  if(K==6){
    float w=gust(A.y,tb,.3);
    return A.yz+rot(p-A.yz,s*(.034*(w-1.)+.004*ds(6.,1.,tb)));
  }
  return p;
}
vec2 place(int h,vec2 p,float s){
  vec4 A=H(h,0);
  int K=int(A.x),po=int(H(h,2).y);
  if(po>0&&po-1!=pose)return vec2(-99.);
  if(K==7){
    vec4 B=H(h,1);
    float P=.75+1.0*hc(ivec2(h,3),1),n=floor((tb-TM)/P+.5),u=(tb-TM)-n*P;
    if(abs(u)>.27||(n!=0.&&B.x<.5))return vec2(-99.);
    ivec2 c=ivec2(h,int(n));
    float g=B.x>1.?1.+u*2.4:(u<-.15?.55:1.)*(A.w<.01&&n!=0.?.6:1.);
    vec2 o=n==0.?vec2(0.):(vec2(hc(c,11),hc(c,12))-.5)*vec2(30.,9.)*A.w;
    return A.yz+(p-A.yz)*g+o;
  }
  if(K==8){
    float P=.8+1.1*hc(ivec2(h,3),1),u=fract((t-TM)/P)*P,d=max(0.,u-.22);
    d=170.*d*d;
    return d>A.w?vec2(-99.):p+vec2(d*.12,d);
  }
  if(K==9){
    int j=int(A.w);
    for(int i=3;i>=0;i--){
      int g=Gi[i];
      if(g<0)continue;
      float r=hc(ivec2(j,g),1),r2=hc(ivec2(j,g),2),r3=hc(ivec2(j,g),3),d;
      vec2 o;
      if(g==0){
        d=t-TM;
        o=A.yz;
      } else{
        if(r>.55*G[i].y)continue;
        d=t-(G[i].x+1.+2.2*r2);
        if(d<0.)continue;
        o=vec2(190.+150.*r3,385.+110.*hc(ivec2(j,g),4));
      }
      float v=150.+130.*r3;
      vec2 q=o+vec2(v*d,20.*d+7.*(sin(4.*d+r2*6.)-sin(r2*6.)));
      if(q.x>430.||q.x<(g==0?-20.:180.))return vec2(-99.);
      vec2 e=p-A.yz;
      float b=floor(d*15.+.001)/15.;
      e=rot(e*vec2(1.,g==0&&b==0.?1.:.35+.65*abs(cos(b*7.+(g==0?0.:r)))),(g==0?0.:r2*6.)+b*(3.+4.*r));
      return q+e;
    }
    return vec2(-99.);
  }
  if(K==13){
    // A LOAD: it lies, slips, falls free, is gone, and grows again. len 0: the mass itself ; len over 0: a lump that was already so far below it at TM
    float t0=sqrt(A.w/150.),e=t-slip,u=slip==TM?e+t0:e-.3*hc(ivec2(h,3),2),y=150.*(u*u-A.w/150.);
    if(A.w<.5){
      if(e<0.)return p;
      if(y<100.)return A.yz+rot(p-A.yz,-1.1*e*dir)+vec2(-9.*e,y);
      return A.yz+vec2(0.,6.)+(p-A.yz-vec2(0.,6.))*ss(7.,26.,e);
    }
    return u<0.||A.z+y>546.-A.y*.02?vec2(-99.):p+vec2(0.,y);
  }
  if(K==14){
    // A FLAKE: the nearer, the larger, faster and clearer. All of them are driven by the same wind ; drift: how much wind has gone by since TM. It falls from the upper edge to the lower one, behind words and number. ps 1: one that is not in the print
    float r=A.w,v=14.+22.*r,L=770.,q=A.z+14.+v*(t-TM),n=floor(q/L);
    bool own=H(h,1).z<.5;
    vec2 c=vec2(n==0.?A.y:hc(ivec2(h,int(n)),7)*440.,q-n*L-14.);
    c.x=n==0.?c.x+dir*.62*v*drift:c.x;
    if(n!=0.||!own)c.x=mod(c.x+(n==0.?0.:dir*.62*v*drift)+14.,440.)-14.;
    float z=(n==0.&&own?1.:.8+.4*hc(ivec2(h,int(n)),8));
    dim=r<.75?.74:r<1.3?.90:1.;
    // and none under the dark band at the foot
    if(!(n==0.&&own))dim*=1.-ss(footy-60.,footy-40.,c.y);
    // round small lettering fewer and dimmer, with no edge to be seen
    if(!(n==0.&&own))for(int i=0;i<4;i++){
      vec2 d=max(max(words[i].xy-c,c-words[i].zw),0.);
      float o=1.-ss(4.,40.,length(d));
      if(hc(ivec2(h,int(n)),9)<(i==1?.35:.62)*o)z=0.;
      dim*=1.-o*(i==1?.4:r<.75?.35:r<1.0?.5:.74);
    }
    if(z<.08||c.x<-12.)return vec2(-99.);
    return c+(p-A.yz)*z;
  }
  if(K==11){
    // a line of the current: slides a little with the wind, comes slowly back
    float r=hc(ivec2(h,3),4);
    return p+vec2((3.+9.*r)*(slow(A.y,t,.1+.5*r)-1.)+1.6*ds(.8+r,r*6.,t),0.);
  }
  if(K==12)return p+s*lid*(.5+vn(p.x*.03))*vec2(.55,1.);
  if(K==10)return p+vec2(creep*ss(556.,625.,p.y)*(.45+1.1*vn(p.y*.045)),0.);
  for(int i=0;i<4;i++){
    p=swing(h,p,s);
    vec4 B=H(h,1);
    if(B.y<0.)break;
    h=int(B.y);
    s=B.z;
  }
  return p;
}
"""

    const val CUT_V = HANG + """layout(location=0)in vec2 a;
layout(location=1)in float hh;
layout(location=2)in vec2 sk;
layout(location=3)in vec4 rim;
""" + WIND + """void main(){
  vec2 p;
  vk=vec2(0.);
  int h=int(hh+.5);
  k=int(sk.y*255.+.5);
  p=place(h,a/32.,sk.x);
  vk=p-a/32.;
  cov=1.;
  if(hh>6e4){
    p=a/32.;
    cov=sk.x;
  }
  // the soft rim: rim.xy which way is out, rim.z how far to the middle of the cut, rim.w 1 on the inner ring, 0 on the outer
  if(dot_>0.){
    float w=rim.z*8.;
    if(dot(rim.xy,rim.xy)>.1){
      vec2 n=place(h,a/32.+rim.xy*.2,sk.x)-p;
      float l=length(n);
      if(l>1e-4&&l<9.){
        n/=l;
        float e=.5*dot_,i=min(e,w);
        p+=rim.w>.5?-n*i:n*e;
        cov=rim.w>.5?min(1.,(w+e)/dot_):0.;
      }
    }
  }
  cov*=dim;
  cov_=cov;
  gl_Position=vec4((p-view.xy)*view.zw*vec2(2.,-2.)+vec2(-1.,1.),0.,1.);
}
"""

    const val LEAF_V = HANG + """layout(location=0)in vec2 c;
layout(location=1)in vec4 q;
layout(location=2)in float hh;
layout(location=3)in float pale;
uniform int soft;
uniform float hits;
uniform ivec2 kl;
""" + WIND + """void main(){
  vec2 p;
  vk=vec2(0.);
  int vi=gl_VertexID,j,ring=0;
  cov=1.;
  if(vi<12){
    int i=vi%3,f=vi/3;
    j=i==0?0:f+i;
    ring=soft;
  } else{
    int q=vi-12,e=q/6,m=q%6;
    bool nx=m==1||m==3||m==4,ou=m==2||m==4||m==5;
    j=(e+(nx?1:0))%6;
    ring=ou?2:1;
  }
  vec2 L[6]=vec2[6](vec2(-.75,.05),vec2(-.35,-.55),vec2(.35,-.40),vec2(1.35,.05),vec2(.3,.46),vec2(-.4,.50));
  int h=int(hh+.5),id=int(c.x*32.+.5)*31+int(c.y*32.+.5);
  float r=hc(ivec2(id,5),1),r2=hc(ivec2(id,5),2);
  float w=gust(c.x,t,.52),wb=max(gust(c.x,tb,.52),slow(c.x,tb,.52+back(h,c.x))),a=q.x+.42*w*ds(8.+7.*r,r2*6.3,t),wide=1.-.35*min(1.,abs(ds(11.+5.*r2,r*6.3,t)))*w;
  // which side is up: every leaf has its own wind at which it turns. The pale ones of the print turn under 1, the dark ones above
  float at=pale>.5?(r<.3?0.:.55+.44*r):1.01+.85*r*r+.25*r2;
  // a leaf struck by a drop is thrown down for a beat
  if(hits>0.&&hc(ivec2(id,int(floor(tb*15.+.5))),12)<hits*w)a+=1.1;
  float fl=tb==TM?0.:.16*wb*(hc(ivec2(id,int(floor(tb*15.+.5))),9)-.5);
  bool up=wb+fl>at;
  k=up?kl.y:kl.x;
  p=c+rot(L[j]*vec2(q.y,q.y*wide),a);
  p=place(h,p,q.z);
  if(ring>0){
    vec2 z=place(h,c,q.z),n=p-z;
    float l=length(n);
    n/=max(l,1e-4);
    p+=ring==1?-n*.5*dot_:n*.5*dot_;
    cov=ring==1?1.:0.;
  }
  cov*=dim;
  cov_=cov;
  gl_Position=vec4((p-view.xy)*view.zw*vec2(2.,-2.)+vec2(-1.,1.),0.,1.);
}
"""

    /** Mode 0 an ink, 1 an ink over inks, 2 wet ground, 3 the ripples of a gust, 4 lines of water, 5 an edge that takes its colour from behind it. */
    const val CUT_F = HD + CH + FR + NI + """vec2 LP(vec2 q,vec4 v){
  vec2 u=(q-v.xy)*v.zw;
  return vec2(u.x,1.-u.y);
}
uniform int mine;
flat in int k;
in vec2 vk;
in float cov_;
uniform sampler2D plate;
uniform vec4 ink[40],gr[40];
uniform sampler2D tK,tF,tQ,tone,takes;
uniform vec3 paper,Kf,Ks,Kg;
uniform float slope[40],on,low;
uniform int fs;
uniform sampler2D steps;
uniform vec4 foot,takesat;
uniform vec4 view;
uniform vec2 size,sheet;
uniform vec4 G[4];
uniform float t;
uniform int mode;
out vec4 o;
float un8(sampler2D s,vec2 q){
  return (textureLod(s,(floor(q)+.5)/512.,0.).r-.50196)*8.;
}
void main(){
  vec2 f=vec2(gl_FragCoord.x,size.y-gl_FragCoord.y)/size,p=view.xy+f/view.zw;
  vec4 I=ink[k],g=gr[k];
  vec2 u=p*3.;
  float cov=cov_*(mine==1?side(p,mode<2?3.:texture(steps,p/sheet).r*3.):1.);
  if(cov<=0.)discard;
  vec2 tq=(p-takesat.xy)/takesat.zw;
  float take=texture(takes,tq).r*step(0.,min(min(tq.x,tq.y),min(1.-tq.x,1.-tq.y)));
  if(mode==5){
    // an edge that grows takes its colour from what lies behind it, turned over: no seam, and the grain goes on
    if(dot(vk,vk)<.02)discard;
    if(cov_<.0)discard;
    if(mine==1&&side(p,0.)<.5)discard;
    o=vec4(texture(plate,LP(p-2.*vk-vec2(1.5,3.),view)).rgb,1.);
    return;
  }
  if(mode==4){
    o=vec4(mix(vec3(1.),exp(-I.rgb*I.a*take),cov),1.);
    return;
  }
  if(mode==3){
    // the gust's foot on the water: no tint, but cut ripples, tapered and unequal, that thicken as it arrives and thin out long after
    float e=0.;
    for(int i=0;i<4;i++){
      float u=t-G[i].x-(p.x+20.)/G[i].w;
      if(u>0.)e+=G[i].y*ss(0.,.5,u)*(1.-ss(G[i].z+.6,G[i].z+4.2,u));
    }
    if(e<=.02||take<.3)discard;
    float v=13.*log(1.+max(0.,p.y-464.)/18.),r=floor(v),c=11.+r*1.5,x=(p.x-7.*(1.-exp(-e*2.)))/c+hc(ivec2(int(r),1),7)*9.,i=floor(x),q=abs(fract(x)-.5)*2.;
    ivec2 z=ivec2(int(i),int(r));
    float len=.35+.6*hc(z,8),h=.30*(1.-q*q/(len*len))*(.5+.5*hc(z,9)),d=h-abs(fract(v)-.35-.3*hc(z,10));
    if(q>len||d<0.||hc(z,6)>e*.80)discard;
    o=vec4(mix(vec3(1.),exp(-I.rgb*.42*min(1.,d*9.)*take),cov),1.);
    return;
  }
  if(mode==2){
    float l=(.74+.16*ss(-10.,60.,-34.+(p.y-546.)*1.16-p.x))*take;
    o=vec4(mix(vec3(1.),exp(-I.rgb*l),cov),1.);
    return;
  }
  float t=g.x*un8(tK,u.yx+vec2(7.,31.))+g.y*un8(tF,u+vec2(float(k)*37.,11.))+g.z*un8(tQ,u+vec2(5.,float(k)*53.)),v=I.a*(1.-t);
  float sx=clamp((p.x+8.)/16.,0.,38.99),to=mix(slope[int(sx)],slope[int(sx)+1],fract(sx));
  if(on>1.5&&p.y>to)discard;
  if(mode==1){
    o=vec4(exp(-I.rgb*v*(1.-.85*ss(715.,745.,p.y)))*cov+1.-cov,1.);
    return;
  }
  if(v>.85)v=.85+.3*(1.-exp((.85-v)/.3));
  vec3 U=step(on,1.5)*on*Kg*.95*ss(-10.,34.,p.y-to)*step(to+8.,p.y)+Kf*1.05*ss(foot.x,foot.y,p.y)+Ks*.62*ss(foot.z,foot.w,p.y),D=I.rgb*v;
  const vec3 L=vec3(.3,.55,.15);
  float un=dot(U,L),cap=1.07,d;
  if(g.x<.013){
    // black over colour is one step darker
    D+=U*.26;
    d=dot(D,L);
    D*=1.+.48*min(.6,un)/max(.3,d);
    cap+=.11*min(.7,un);
  } else D+=U;
  d=dot(D,L);
  if(d>cap)D*=(cap+.215*(1.-exp((cap-d)/.215))+.03*(d-cap))/d;
  vec3 m=1.+(texture(tone,p/sheet).rgb-.50196)*.4;
  // what lies under an ink shows through it a little (g.w): black over leaves is darker than black over paper, weeds over weeds too
  vec3 C=paper/255.*m;
  if(g.x<.013)D*=1.+low*min(1.,un);
  if(fs>=0){
    // a flake is bare paper in every block. It is hidden by all that stands nearer than it falls
    if(texture(steps,p/sheet).r*3.>float(fs)+.5)discard;
    o=vec4(C*mix(vec3(1.),vec3(.50,.55,.68),night)*cov,1.-cov);
    return;
  }
  vec3 L0=C*exp(-D);
  o=vec4(max(L0-g.w*C*exp(-U),0.)*dark(L0)*cov,1.-cov*(1.-g.w));
}
"""

    /** The rain is a mass: every stroke is reckoned from its number and the number of its short life. `act` 0 the veil far off, 1 the strokes, 2 what the ground answers. */
    const val RAIN_V = HD + CH + FR + """uniform vec2 share;
// how much falls: before the front, behind it
uniform vec4 G[4],view;
uniform float t,rt,rate,dir,dot_;
// of this picture: where each depth ends, slant, amount, face, fields of splashes, path
uniform vec4 land,face,veil,off;
uniform float slant,amount,drift;
uniform vec4 tickA[8],tickB[8];
uniform int nticks;
uniform vec3 pathA,pathB;
uniform highp sampler2D where;
float T0,R0;
// when this stroke was born: slant and right to be there are settled then, and hold for its life
uniform vec2 sheet;
uniform vec4 box[4];
uniform int act,step_;
out vec2 uv;
flat out vec4 look;
const float TM=10.;
float wind(float x,float T){
  float w=.27;
  for(int i=0;i<4;i++){
    float u=T-G[i].x-((dir>0.?x:sheet.x-x)+20.)/G[i].w;
    if(u>0.&&u<G[i].z+1.7)w+=G[i].y*ss(0.,.42,u)*(1.-ss(G[i].z,G[i].z+1.7,u));
  }
  return w;
}
float n2(vec2 p){
  vec2 i=floor(p),f=p-i;
  f=f*f*(3.-2.*f);
  ivec2 c=ivec2(i);
  return mix(mix(hc(c,1),hc(c+ivec2(1,0),1),f.x),mix(hc(c+ivec2(0,1),1),hc(c+ivec2(1,1),1),f.x),f.y);
}
// words, number and her face are kept free by thinning, wide and soft
float thin(vec2 p){
  float a=1.;
  for(int i=0;i<3;i++){
    vec2 d=max(max(box[i].xy-p,p-box[i].zw),0.);
    a*=mix(.10,1.,ss(0.,46.,length(d)));
  }
  return face.w>0.?a*ss(face.z,face.w,length(p-face.xy)):a;
}
// how much falls at this place
float there(vec2 p){
  float f=fr.z<.5?share.x:mix(share.x,share.y,side(p,min(2.,float(step_))))+(share.y>share.x?max(0.,1.-abs(off_(p)-70.*float(step_))/70.)*.9:0.);
  return amount*f*textureLod(where,(p-vec2(drift,0.))/sheet,0.).r;
}
// how thick it falls here and now
float mass(vec2 p,float w){
  return there(p)*(.62+.36*w)*mix(.50,1.34,ss(.30,.70,n2(vec2(dir*p.x*.0085+p.y*.0026-R0*1.1,p.y*.0022+R0*.12))));
}
// a line w broad: where the edge is not smoothed by the chip, it is laid one dot broader, and the paper takes its true share of every dot
float edge(float x,float w){
  float b=(x-.5)*(w+2.*dot_);
  uv=vec2(b,w);
  return b;
}
void main(){
  int i=gl_InstanceID;
  vec2 c=vec2(gl_VertexID&1,gl_VertexID>>1);
  uv=c;
  gl_Position=vec4(-9.,-9.,0.,1.);
  look=vec4(0.);
  float a=hc(ivec2(i,1),21),b=hc(ivec2(i,2),21),P=act==0?2.6+2.*a:act==2?.10+.10*a:.10+.045*a,T=(act==0?t:rt)/P+b*7.;
  int n=int(floor(T));
  float u=T-float(n);
  ivec2 k=ivec2(i,n);
  T0=act==0?t:t-u*P/rate;
  R0=act==0?t:rt-u*P;
  // the breadth and height one sees
  float vx=view.x,vy=view.y,vw=1./view.z;
  float r1=hc(k,1),r2=hc(k,2),r3=hc(k,3),r4=hc(k,4),r5=hc(k,5),len,wd,al,V;
  vec2 p;
  if(act==0){
    // the veil: broad slanted flats before the hills, slow, thicker where the gust is
    p=vec2(mix(vx-60.,vx+vw+40.,r1)+22.*u*P*dir,mix(veil.x,veil.y,r2));
    len=mix(60.,96.,r3);
    wd=mix(7.,20.,r4*r4);
    float w=wind(p.x,t);
    if(r5>(.5*w+.12)*min(1.,there(p)))return;
    al=veil.w*ss(0.,.18,u)*(1.-ss(.8,1.,u));
    vec2 d=vec2(dir*(.20+.20*w),1.);
    len=min(len,veil.z-p.y);
    if(len<8.)return;
    vec2 q=p+d*len*c.y+vec2(wd*(c.x-.5),0.);
    look=vec4(al,0.,1.,0.);
    gl_Position=vec4((q-view.xy)*view.zw*vec2(2.,-2.)+vec2(-1.,1.),0.,1.);
    return;
  }
  if(act==1){
    // THE LAW OF DEPTH: step 0 falls far off, behind yard and farm ; 1 before the farm and behind the tree, the sheets and her ; 2 before everything
    float cls=hc(ivec2(i,3),21),ld=step_==0?land.x:step_==1?mix(land.y,land.z,hc(k,9)):land.w;
    {
      // three depths: far and hair fine ; a dense middle ; a few near us that are gone at once
      bool far=step_==0,near=step_==2&&cls>.90;
      p=vec2(vx+(dir>0.?mix(-90.,vw+30.,r1):mix(-30.,vw+90.,r1)),mix(vy+40.,ld-4.,r2));
      len=far?mix(26.,96.,r3):near?mix(70.,130.,r3):mix(44.,150.,r3*r3);
      wd=far?.50:near?1.1:.66;
      al=far?.50:near?.60:.62;
      V=far?520.:near?1050.:760.;
    }
    float w=wind(p.x,T0);
    if(r5>mass(p,w))return;
    // two slants, some four degrees apart
    float s=(.47+.17*(w-1.)*1.25+(r4<.42?.072:0.))*slant/.47;
    vec2 d=vec2(dir*s,1.);
    vec2 h=p+d*V*u*P;
    len=min(len,ld-h.y);
    if(len<5.)return;
    float f=min(thin(h),min(thin(h+d*len*.5),thin(h+d*len)));
    if(hc(k,6)>f)return;
    vec2 N=normalize(vec2(d.y,-d.x));
    // it comes and goes softly: its head runs out first, its tail follows
    float hd=ss(0.,.42,u),tl=ss(.55,1.,u);
    al*=ss(0.,.16,u)*(1.-ss(.86,1.,u));
    vec2 q=h+d*len*mix(tl,hd,c.y)+N*edge(c.x,wd);
    look=vec4(al,wd,2.,(r4-.5)*.05);
    gl_Position=vec4((q-view.xy)*view.zw*vec2(2.,-2.)+vec2(-1.,1.),0.,1.);
    return;
  }
  // the ground answers: ticks thrown up from yard, path and puddles, spray off the ridges, spots on the path
  float q0=hc(ivec2(i,4),21),w,sz;
  bool spot=pathB.x>pathA.x&&q0>.86;
  if(spot){
    P=1.4+1.6*a;
    T=t/P+b*7.;
    n=int(floor(T));
    u=T-float(n);
    k=ivec2(i,n);
    r1=hc(k,1);
    r2=hc(k,2);
    r3=hc(k,3);
    r4=hc(k,4);
    r5=hc(k,5);
  }
  if(spot){
    float v=r2;
    p=vec2(mix(mix(pathA.y,pathA.z,r1),mix(pathB.y,pathB.z,r1),v*v),mix(pathA.x,pathB.x,v));
    sz=(1.2+2.6*v)*(.6+.8*r3);
    if(r5>(.35+.6*wind(p.x,t))*min(1.,there(p)))return;
    look=vec4(.42,0.,3.,0.);
    vec2 q=p+(c-.5)*vec2(sz*2.3,sz);
    gl_Position=vec4((q-view.xy)*view.zw*vec2(2.,-2.)+vec2(-1.,1.),0.,1.);
    return;
  }
  if(nticks<1)return;
  if(pathB.x>pathA.x)q0/=.86;
  int f=0;
  for(;f<nticks-1&&q0>tickB[f].x;f++)q0-=tickB[f].x;
  vec4 A=tickA[f],B=tickB[f];
  float e=B.w>.5?sqrt(r2):r2;
  p=vec2(mix(max(A.x,vx-6.),min(A.z,vx+vw+6.),r1),mix(A.y,A.w,e));
  if(A.x>=A.z||p.x<A.x||p.x>A.z)return;
  sz=mix(B.y,B.z,e);
  w=wind(p.x,T0);
  float am=(.30+.70*w)*min(1.,there(p));
  if(r5>am||length(p-off.xy)<off.z)return;
  float g=(r3-.5)*1.5+.35*dir*w;
  len=sz*(.55+.75*r4)*(u<.5?.7:1.15);
  p.y-=u<.5?0.:sz*.35;
  vec2 d=vec2(g,-1.),N=normalize(vec2(-d.y,d.x));
  vec2 q=p+d*len*c.y+N*edge(c.x,.6*(1.-.6*c.y));
  look=vec4(.85,0.,4.,0.);
  gl_Position=vec4((q-view.xy)*view.zw*vec2(2.,-2.)+vec2(-1.,1.),0.,1.);
}
"""

    const val RAIN_F = HD + NI + """vec2 LP(vec2 q,vec4 v){
  vec2 u=(q-v.xy)*v.zw;
  return vec2(u.x,1.-u.y);
}
in vec2 uv;
flat in vec4 look;
uniform highp float dot_;
uniform sampler2D plate,steps;
uniform int step_;
uniform vec4 view;
uniform vec2 size,sheet;
uniform vec3 veilk,cdark,cpale;
uniform vec2 ckeep;
out vec4 o;
void main(){
  vec2 p=view.xy+vec2(gl_FragCoord.x,size.y-gl_FragCoord.y)/size/view.zw;
  float a=look.x;
  if(look.z==2.||look.z==4.)a*=max(0.,min(uv.y*.5,uv.x+.5*dot_)-max(-uv.y*.5,uv.x-.5*dot_))/dot_;
  // everything that stands nearer hides it ; splashes and spots like the middle rain
  if(texture(steps,p/sheet).r*3.>(look.z==1.?0.:look.z>2.?1.:float(step_))+.5)discard;
  if(look.z==1.){
    o=vec4(veilk*mix(1.,.4,night)*a,a);
    return;
  }
  if(look.z==3.){
    vec2 q=uv*2.-1.;
    if(dot(q,q)>1.)discard;
    o=vec4(vec3(.42,.36,.28)*a,a);
    return;
  }
  if(look.z==4.){
    o=vec4(vec3(.93,.89,.76)*mix(vec3(1.),vec3(.42,.48,.62),night)*a,a);
    return;
  }
  // dark over what is light, a little paler over the dark sky
  vec3 b=texture(plate,LP(p,view)).rgb;
  // judged by the neighbourhood, not by the grain
  float R=step_==0?1.:3.2,l=dot(b*.6+texture(plate,LP(p+R*vec2(5.,3.),view)).rgb*1.1+texture(plate,LP(p+R*vec2(-4.,5.),view)).rgb*1.1+texture(plate,LP(p+R*vec2(3.,-6.),view)).rgb*1.1+texture(plate,LP(p+R*vec2(-6.,-3.),view)).rgb*1.1,vec3(.06,.11,.03))+look.w;
  vec3 k=l<.42?b+cdark*mix(1.,.55,night):mix(cpale,b*ckeep.x,ckeep.y);
  if(l<.42)a*=.80;
  o=vec4(k*a,a);
}
"""

    /** Snow and hail out of numbers alone. A flake is a cut shape of eight unequal corners, never a disc. */
    const val SNOW_V = HD + CH + """uniform vec4 view,words[4],land;
uniform float t,dir,gone,slant,amount,drift,dot_,footy;
uniform vec2 sheet,rr;
uniform int first,hail;
uniform highp sampler2D where;
out float edge;
out float a;
const float TM=10.;
void main(){
  int i=gl_InstanceID+first,v=gl_VertexID,k=v/3,m=v%3;
  gl_Position=vec4(-9.,-9.,0.,1.);
  edge=0.;
  a=0.;
  float vx=view.x-14.,vy=view.y-14.,X=1./view.z+28.,L=1./view.w+28.,r=mix(rr.x,rr.y,pow(hc(ivec2(i,3),31),1.6));
  float sp=hail==1?430.*(.85+.3*hc(ivec2(i,5),31)):14.+22.*r,ld=mix(land.y,land.z,hc(ivec2(i,6),31))-vy,C=hail==1?ld+sp*.34:L,q=hc(ivec2(i,4),31)*C+sp*(t-TM),n=floor(q/C),y=q-n*C;
  ivec2 id=ivec2(i,int(n));
  if(hail==1)ld=mix(land.y,land.z,hc(id,6))-vy;
  float x=hc(id,7)*X+dir*slant*(hail==1?y:sp*gone);
  bool up=false;
  if(hail==1&&y>ld){
    float s=(y-ld)/(sp*.34);
    if(s>1.)return;
    float h=6.+8.*hc(id,9);
    x=hc(id,7)*X+dir*slant*ld+dir*7.*s;
    y=ld-4.*h*s*(1.-s);
    up=true;
  }
  vec2 c=vec2(vx+mod(x,X),vy+y);
  float z=.8+.4*hc(id,8);
  if(hc(id,10)>min(1.,amount)*textureLod(where,(c-vec2(drift,0.))/sheet,0.).r)return;
  a=r<.75?.74:r<1.3?.90:1.;
  if(hail==0)a*=1.-ss(footy-60.,footy-40.,c.y);
  for(int j=0;j<4;j++){
    vec2 d=max(max(words[j].xy-c,c-words[j].zw),0.);
    float o=1.-ss(4.,40.,length(d));
    if(hc(id,9)<(j==1?.35:.62)*o)return;
    a*=1.-o*(j==1?.4:r<.75?.35:r<1.0?.5:.74);
  }
  if(m>0){
    int e=(k+m-1)%8;
    float w=float(e)*.7854,R=r*z*(.84+.30*hc(ivec2(i,e),12));
    vec2 o=vec2(cos(w),sin(w))*vec2(1.,1.12)*R;
    if(hail==1&&!up&&o.y<0.)o.y*=3.2;
    float g=dir*slant*.6;
    o=vec2(o.x-g*o.y*(hail==1?1.6:0.),o.y);
    c+=o*(1.+.5*dot_/R);
  } else edge=(r*z)/dot_+.5;
  gl_Position=vec4((c-view.xy)*view.zw*vec2(2.,-2.)+vec2(-1.,1.),0.,1.);
}
"""

    const val SNOW_F = HD + NI + """in float edge,a;
uniform vec3 flake;
uniform sampler2D steps;
uniform int step_;
uniform vec4 view;
uniform vec2 size,sheet;
out vec4 o;
void main(){
  vec2 p=view.xy+vec2(gl_FragCoord.x,size.y-gl_FragCoord.y)/size/view.zw;
  if(texture(steps,p/sheet).r*3.>float(step_)+.5)discard;
  float c=a*clamp(edge,0.,1.);
  o=vec4(flake*mix(vec3(1.),vec3(.50,.55,.68),night)*c,c);
}
"""
}
