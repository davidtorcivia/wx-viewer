/* THE LIVE PRESS. Prints the wood blocks of the river with any inks, on the graphics chip (WebGL2), by the law of ../press/plain: transparent inks over paper.
   const p=await LivePress.open(canvas,{blocks:PRESS_BLOCKS,still:L=>'picture.webp'})   blocks: blocks/blocks.js ; still: finished picture, shown for ever where there is no WebGL2
   p.print(LIGHT(h))              prints one light of ../lights.js. Whatever it leaves out is as in the approved picture: p.print({set:'calm'}) is the approved calm
   p.print(a,b,t)                 the light between two: numbers in a straight line, inks in OKLab. If they belong to two cuttings (set) the new one comes in behind a slanted front
   p.play(true|false)             reeds, water, smoke and rain move in steps, p.fps of them a second ; false: the picture stands still
   p.live (false = finished pictures), p.ms(n) time of a frame in ms                What each part of a light does: PRESS.md */
(()=>{
/* ---------------------------------------------------------------- numbers of the engine */
const rnd=s=>{let z=(s*7919)%2147483647||1;return()=>(z=(z*16807)%2147483647)/2147483647},cl=(x,a=0,b=1)=>x<a?a:x>b?b:x;
const hash=(x,y)=>{let n=Math.sin(x*127.1+y*311.7)*43758.5453;return n-Math.floor(n)},noise=(x,y)=>{const i=Math.floor(x),j=Math.floor(y),f=x-i,g=y-j,u=f*f*(3-2*f),v=g*g*(3-2*g);return(hash(i,j)*(1-u)+hash(i+1,j)*u)*(1-v)+(hash(i,j+1)*(1-u)+hash(i+1,j+1)*u)*v};
const TW=512,TH=4096,N=512,M=511;
//TILES//
/* ---------------------------------------------------------------- colour */
const lin=v=>{v/=255;return v<=.04045?v/12.92:((v+.055)/1.055)**2.4},gam=v=>255*(v<=0?0:v<=.0031308?12.92*v:1.055*v**(1/2.4)-.055);
const toLab=([r,g,b])=>{r=lin(r);g=lin(g);b=lin(b);const l=Math.cbrt(.4122214708*r+.5363325363*g+.0514459929*b),m=Math.cbrt(.2119034982*r+.6806995451*g+.1073969566*b),s=Math.cbrt(.0883024619*r+.2817188376*g+.6299787005*b);return[.2104542553*l+.793617785*m-.0040720468*s,1.9779984951*l-2.428592205*m+.4505937099*s,.0259040371*l+.7827717662*m-.808675766*s]};
const toRgb=([L,a,b])=>{const l=(L+.3963377774*a+.2158037573*b)**3,m=(L-.1055613458*a-.0638541728*b)**3,s=(L-.0894841775*a-1.291485548*b)**3;return[4.0767416621*l-3.3077115913*m+.2309699292*s,-1.2684380046*l+2.6097574011*m-.3413193965*s,-.0041960863*l-.7034186147*m+1.707614701*s].map(v=>cl(gam(v),0,255))};
const mix=(a,b,t)=>a+(b-a)*t;
/* two inks with strengths. An ink that is not printed on one side has no colour there */
const mixInk=(a,b,t,sa=a[3]??1,sb=b[3]??1)=>{if(t<=0)return a;if(t>=1)return b;const A=toLab(a),B=toLab(b),wa=Math.abs(sa)*(1-t),wb=Math.abs(sb)*t,w=wa+wb,u=w<1e-6?t:mix(t,wb/w,sa*sb===0?1:.0);const c=toRgb([0,1,2].map(i=>mix(A[i],B[i],u)));return[...c,mix(sa,sb,t)]};
/* ---------------------------------------------------------------- shaders */
const VS=`#version 300 es
void main(){vec2 c=vec2(gl_VertexID&1,gl_VertexID>>1);gl_Position=vec4(c*2.-1.,0.,1.);}`;
const HD=`#version 300 es
precision highp float;precision highp int;precision highp sampler2D;precision highp sampler2DArray;
float ss(float a,float b,float x){x=clamp((x-a)/(b-a),0.,1.);return x*x*(3.-2.*x);}
`;
/* tiles hold a noise of spread 1 as v/8+.5 ; arcs, breaks and pricks */
const TILES=`uniform sampler2D tS,tK,tF,tQ,tB,tD,tG;
float un8(float v){return (v-.50196)*8.;}
float stk(float x,float v){return un8(textureLod(tS,vec2((x+.5)/512.,(floor(v)+.5)/4096.),0.).r);}
float til(sampler2D t,float u,float v){return un8(textureLod(t,(vec2(floor(u),floor(v))+.5)/512.,0.).r);}
uniform sampler2D tab;uniform sampler2DArray lat;
/* one plank: what it leaves of the load at p (dp). row: its line in tab, l: its slow unevenness */
float plank(int row,vec2 p,float l,vec2 off,float mid){
 vec4 n=texelFetch(tab,ivec2(0,row),0),a=texelFetch(tab,ivec2(1,row),0),b=texelFetch(tab,ivec2(2,row),0),c=texelFetch(tab,ivec2(3,row),0),d=texelFetch(tab,ivec2(4,row),0);
 // n seeds ; a sd,cx,cy,flat ; b s,p,h,k ; c a(ngle),q,f,m ; d g,d,o,b ; e tan,qz,fleck,ws
 vec4 e=texelFetch(tab,ivec2(5,row),0);vec4 L=textureLod(lat,vec3((p/8.+.5)/vec2(textureSize(lat,0).xy)+off,l),0.);
 float mo=l<.5?L.r*c.w+L.b:L.r,wv=L.g,u=p.x*3.,v=p.y*3.,ca=cos(c.x),sa=sin(c.x),x0=n.y*3.+a.x;
 float kf=til(tK,u*ca+v*sa+n.w,v*ca-u*sa+n.z),ff=til(tF,u+n.z,v+n.w),t=mo+(b.w*kf+c.z*ff)*(1.+.9*mid);
 if(b.x>0.)t+=b.x*stk(u*.2222+n.x,(v+wv*1.5-(u-618.)*e.x)*b.y+x0)*(1.+.35*mid);
 if(b.z>0.)t+=b.z*stk(u*.31+n.z,(v+wv*.8-(u-618.)*e.x)*1.9+x0*3.)*(1.+.6*mid);
 if(c.y>0.)t+=c.y*til(tQ,u/e.y+n.x,v/e.y+n.y);
 if(d.w>0.)t+=d.w*til(tB,u*.5+n.y,v*.5+n.z);
 if(d.x>0.)t+=d.x*stk(u*.05+n.w,length(vec2((u-a.y*3.)*a.w*.9,v-a.z*3.))*.34+n.x*5.);
 float g=1.-t;
 if(d.y>0.)g*=1.-e.z*d.y*textureLod(tD,(vec2(u+n.y*2.,v+n.x*2.)+.5)/1024.,0.).r*(.8+.4*mid);
 if(d.z>0.)g*=1.-d.z*(.3+.7*e.z)*textureLod(tG,(vec2(u+n.x,v+n.z)+.5)/512.,0.).r;
 return max(g,0.);}
`;
/* the flat blocks get their grain once: it lies on the block and goes where the block goes */
const INKF=HD+TILES+`uniform sampler2D iL,iI,iT,iU;uniform int front;uniform ivec2 off;uniform vec2 px;out vec4 o;
float one(float g,int id,vec2 p){if(g<.004||id==0)return g;float m=0.;for(int i=0;i<4;i++){vec2 d=vec2(float(i&1)-.5,float(i>>1)-.5)*.25;m+=plank(id,p+d,0.,vec2(fract(float(id)*.377),fract(float(id)*.619)),g<1.?4.*g*(1.-g):0.);}return g*m*.25;}
void main(){ivec2 c=ivec2(gl_FragCoord.xy);vec2 p=(gl_FragCoord.xy+vec2(off))*px;vec4 l=texelFetch(iL,c,0)*1.275,t=texelFetch(iT,c,0)*1.275;ivec4 i=ivec4(texelFetch(iI,c,0)*255.+.5),j=ivec4(texelFetch(iU,c,0)*255.+.5);
 float th=front==1?t.g:t.r;int tj=front==1?j.g:j.r;o=vec4(l.r,one(l.g,i.g,p),one(l.b,i.b,p),one(th,tj,p))/1.275;}`;
const IDF=HD+`uniform sampler2D iI,iU;uniform int front;out vec4 o;void main(){ivec2 c=ivec2(gl_FragCoord.xy);vec4 i=texelFetch(iI,c,0),j=texelFetch(iU,c,0);o=vec4(i.rgb,front==1?j.g:j.r);}`;
const COVF=HD+`uniform sampler2D iA,iB,iC,iD;layout(location=0)out vec4 a;layout(location=1)out vec4 b;layout(location=2)out vec4 c;void main(){ivec2 p=ivec2(gl_FragCoord.xy);vec4 A=texelFetch(iA,p,0),B=texelFetch(iB,p,0),C=texelFetch(iC,p,0),D=texelFetch(iD,p,0);float k=1.275;a=vec4(A.rgb*k,D.r*k);b=vec4(B.rgb*k,C.r*k);c=vec4(C.gb*k,D.gb*k);}`;
/* the grain of the wide wipes: r,g what two planks leave of the load, b the streaks at the end of a wipe, a its slow waver */
const GRF=HD+TILES+`uniform sampler2D iA,iB,iC;uniform vec2 px;uniform vec4 rg[10];uniform vec4 rh[10];uniform vec4 rs[10];out vec4 o;
float lk(vec2 p,float l){return textureLod(lat,vec3((vec2((p.x+40.)/10.,p.y/12.)+.5)/vec2(textureSize(lat,0).xy),l),0.).a;}
void main(){ivec2 q=ivec2(gl_FragCoord.xy);vec2 P=gl_FragCoord.xy*px;vec3 A=texelFetch(iA,q,0).rgb,B=texelFetch(iB,q,0).rgb,C=texelFetch(iC,q,0).rgb;
 float c[10];c[0]=A.r;c[1]=A.g;c[2]=B.r;c[3]=B.g;c[4]=B.b;c[5]=C.r;c[6]=A.b;c[7]=C.g;c[8]=C.b;c[9]=0.;int k=0;float m=0.;for(int i=0;i<9;i++)if(c[i]>.01&&c[i]>=m-.03&&(i<8||P.y>742.+4.*sin(P.x*.05))){m=max(m,c[i]);k=i;}
 vec4 r=rg[k],h=rh[k],e=rs[k];// rows of plank a and b, layers a and b ; h: top of the block, hair pitch, streakiness, turn
 vec4 z=vec4(0.);for(int i=0;i<4;i++){vec2 p=P+vec2(float(i&1)-.5,float(i>>1)-.5)*.25;z.r+=plank(int(r.x),p,r.z,vec2(0.),.5);z.g+=plank(int(r.y),p,r.w,vec2(0.),.5);
  vec4 n=texelFetch(tab,ivec2(0,int(e.x)),0);float v0=p.y-(p.x-e.w)*e.z,w=lk(vec2(p.x,v0-h.x),e.y),ku=p.x*3.+n.x,kv=v0*3.+n.z;
  z.b+=clamp((stk(p.x/1.5+n.x,(v0+w*.35)*h.y+n.y*7.)*.80+.66*til(tK,ku,kv))*h.z+(1.-h.z)*.9*(til(tQ,p.x*3.+n.w,kv)*.8+til(tF,ku,kv)*.6),-1.9,1.9);z.a+=w;}
 z*.25;z*=.25;o=vec4(z.r/1.6,z.g/1.6,z.b/4.+.5,z.a/12.+.5);}`;
/* the sheet */
const PAF=HD+TILES+`uniform sampler2D iH;uniform vec2 px;out vec4 o;void main(){vec2 P=gl_FragCoord.xy*px;vec4 z=vec4(0.);for(int i=0;i<4;i++){vec2 p=P+vec2(float(i&1)-.5,float(i>>1)-.5)*.25;float u=p.x*3.,v=p.y*3.;vec4 t=textureLod(lat,vec3((p/8.+.5)/vec2(textureSize(lat,0).xy),1.),0.);
 z.r+=1.+t.r+.0085*til(tF,u+31.,v+7.)+.0052*til(tQ,u*.7+31.,v*.7+7.)+.0078*til(tK,v*.7+5.,u+211.)*clamp(1.+14.*t.g,0.,2.);z.g+=t.g;z.b+=t.b;}
 z*=.25;float h=textureLod(iH,P/vec2(412.,892.),0.).a;o=vec4((z.r-h*.075-.8)*2.5,z.g*4.+.5,h,z.b);}`;
/* people and animals stand in the place: their shape knocks out what is behind it, then their own lines and colours. whole dots only, so they stay as sharp as the rest */
const FIGF=HD+`uniform sampler2D a,b,fl,fi,fs;uniform ivec4 q;uniform ivec4 z;layout(location=0)out vec4 l;layout(location=1)out vec4 d;layout(location=2)out vec4 e;
void main(){ivec2 c=ivec2(gl_FragCoord.xy);l=texelFetch(a,c,0);d=texelFetch(b,c,0);e=vec4(0.);if(z.x==0)return;ivec2 p=c-q.xy;if(z.y==1)p.x=z.x-1-p.x;if(p.x<0||p.y<0||p.x>=z.x||p.y>=z.z)discard;
 if(z.w==1){float x=float(c.x),y=float(c.y);if(y<1003.&&x>(y<973.?533.+(973.-y)*.872:min(545.,533.+(y-973.)*1.7)))discard;} // somebody goes behind the farm
 p+=q.zw;
 vec4 L=texelFetch(fl,p,0),I=texelFetch(fi,p,0);float s=min(1.,texelFetch(fs,p,0).r*1.275);if(s<=0.&&L.r<=0.)discard;l*=1.-s;if(L.r>l.r){l.r=L.r;d.r=I.r;}if(L.g>l.g){l.g=L.g;d.g=I.g;}if(L.b>l.b){l.b=L.b;d.b=I.b;}e=vec4(s);}`;
/* one small map: r,g the approved storm cloud, b how far from the near bank, a the mist */
const MAPF=HD+`uniform sampler2D a,b;out vec4 o;void main(){ivec2 c=ivec2(gl_FragCoord.xy);o=vec4(texelFetch(a,c,0).rg,texelFetch(b,c,0).rg);}`;
const FRAME=HD+`uniform vec4 fit;uniform float fith;uniform sampler2D c0,c1,c2,bW,iW,bR,iR,gr,pa,cd,sm,rn,pal,tS,fg,ca;
uniform vec2 size,px;uniform vec3 paper,tint;uniform vec4 sunp,moonp,sky2,wnd,smk,misc,misc2,curt,mst[3],glt,bars[8],bars2[8];uniform int nb,nc;uniform vec4 cw[3],cv[3],hill,nearw,foot;uniform vec4 nk[10];uniform int slope;out vec4 o;
vec4 T(int x,int y){return texelFetch(pal,ivec2(x,y),0);}
float un8b(float v){return (v-.50196)*8.;}
float h1(float n){return fract(sin(n*12.9898)*43758.5453);}
float h2(vec2 p){return fract(sin(dot(p,vec2(12.9898,78.233)))*43758.5453);}
float vn(float x){float i=floor(x),f=fract(x);f=f*f*(3.-2.*f);return mix(h1(i),h1(i+1.),f);}
vec3 D=vec3(0.),N=vec3(0.);float dT=0.;const vec3 LP=vec3(.30,.55,.15);
/* a pull: its load at height v */
float gd(vec4 b,float s,float v){float u=clamp((v-b.y)/(b.z-b.y),0.,1.);return b.x+(s-b.x)*pow(1.-u*u*(3.-2.*u),b.w);}
void lay(vec3 K,float g){if(g>0.){D+=K*g;dT+=dot(K,LP)*g;}}
/* the sheet fills up by what was put on, not by what the grain left: so the grain is still seen in the darkest tone */
void layg(vec3 K,float g,float m){if(g>0.){D+=K*g*m;dT+=dot(K,LP)*g;}}
float pull(int r,int k,vec2 p,vec4 g,float ws,out vec3 K){int x=k*3;vec4 a=T(x,40+r);K=a.rgb;if(a.a==0.)return 0.;vec4 b=T(x+1,40+r),c=T(x+2,40+r);float v=p.y-(p.x-c.w)*c.x,sg=sign(a.a),s=abs(a.a),top=max(s,abs(b.x));b.x*=sg;
 float s0=gd(b,s,v),G=abs(gd(b,s,v+4.)-gd(b,s,v-4.))/8.,V=v+min(1.,.0125/max(G,1e-5))*g.a*.6;
 if(G>.0004)V+=ss(.004,.09,s0/top)*min(6.,.036*clamp(top/.6,.4,1.)*(.25+.75*ws)/G)*g.b;
 float f=gd(b,s,V),tk=.34*clamp(top/.7,.3,1.),th=1.-f/tk;if(th>0.&&G>.0006){f*=1.+th*(.42*g.b-.06)*ws;if(f<.03)f*=max(0.,f)/.03;}
 if(c.y!=c.z)f*=ss(c.y,c.z,v);return max(f,0.)*sg;}
float press(float v){return v<.85?v:.85+.3*(1.-exp((.85-v)/.3));}
/* a disc cut with a knife */
float disc(vec2 p,vec3 c){vec2 d=p-c.xy;float a=atan(d.y,d.x),r=c.z*(1.+.018*(vn(a*1.9+7.)-.5)+.012*(vn(a*4.7+3.)-.5));return clamp((r-length(d))/px.x+.5,0.,1.);}
/* light on the water: level cuts under the light, crowded far off, open and wide near us */
float path(vec2 p,float x,float w,float st){float y=p.y-436.;if(y<0.)return 0.;const float g=.021;float n=floor(log(1.+y*g/1.9)/log(1.+g)),y0=1.9*(pow(1.+g,n)-1.)/g,H=1.9+y0*g,f=(y-y0)/H;
 float h=h1(n+.5),h3=h1(n*1.7+9.),k=floor(h1(n*3.1+st)*3.)-1.;float W=w*(.45+1.15*h*h)*(1.+y*.009),c=x+(h3-.5)*w*1.15*(1.+y*.007)+k*1.3,z=(p.x-c)/W,sk=(h1(n*2.3+4.)-.5)*.9,u=abs(z-sk*(1.-min(1.,z*z)));
 // a cut is a wedge with two points and a flat under side, never a lens ; some are broken once
 float th=(.24+.30*h)*pow(max(0.,1.-u),.62)*(.86+.28*vn(p.x*.35+n*7.))*step(.12,h1(n*5.3+2.)),gp=abs(z-(h1(n*4.1+1.)-.5)*1.3);th*=ss(.0,.10,gp-.07*step(.45,h1(n*6.7)));
 return ss(0.,px.y*1.2/H,min(th*.62-(f-.5),th*1.25-(.5-f)));}
/* cloud that comes in from the sides: level sheets, cut hard below with long facets, one flat tone, wiped off above, broken where they run out. bars: side, y, reach, height ; bars2: share, drift, number. x: the cloud, y: the light along its cut edge */
float ln1(float x){float i=floor(x),f=fract(x);return mix(h1(i),h1(i+1.),f);}
vec2 cloudbars(vec2 p,float str){vec2 o=vec2(0.);for(int i=0;i<nb;i++){vec4 b=bars[i],c=bars2[i];if(p.y>b.y+16.||p.y<b.y-b.w*1.3-16.)continue;float n=c.z,q=(b.x<0.?p.x:412.-p.x)+c.y*b.x,e=1.-q/b.z;if(e<=0.)continue;e=min(e,1.);
 float edge=b.y+(vn(p.x*.0075+n*3.7+20.)-.5)*11.+(ln1(p.x*.031+n*1.9+9.)-.5)*3.4+(ln1(p.x*.11+n*2.7)-.5)*1.1+(1.-e)*(mod(n,2.)>.5?-7.:4.);
 float h=b.w*(.22+.78*pow(e,.55))*(.72+.56*ln1(p.x*.019+n*5.1+3.)),d=(edge-p.y)/max(h,.1),k=d*(1.+.13*str);
 float body=clamp((edge-p.y)/px.y*.5+.5,0.,1.)*(1.-ss(.24,1.,k))*(.80+.20*ss(.5,0.,k)),end=ss(0.,.10,e+.035*str*(1.-e)-.02);
 float a=body*end*c.x*(1.+.06*str);o=max(o,vec2(a,ss(2.3,1.2,edge-p.y+.35*str)*min(1.,a*1.2)));}return min(o,1.);}
/* the clouds of blocks/clouds.py: x the cut edge, sharp on any screen ; y the black block ; z the grey one. cw: x,y off the drawn place, first row on the sheet, first height ; cv: strength, height, hangs from the top, light along the cut foot */
/* the masses are not cut but wiped: their hem is a field in the wood, the comb of the plank tears it */
vec4 cutcloud(int i,vec2 p,float st){vec4 w=cw[i],c=cv[i];vec2 q=p-w.xy;float v=q.y-w.w;if(c.z>.5){v=max(v,.6);if(v>c.y-.6)return vec4(0.);vec3 t=textureLod(ca,vec2(clamp(q.x+206.,1.,823.)/824.,(w.z*2.+v)/float(textureSize(ca,0).y)),0.).rgb;float a=ss(.02,.98,t.r+st*.14*4.*t.r*(1.-t.r));return vec4(a,a*t.g*(1.+st*.035),a*t.b,0.);}if(v<.25||v>c.y-.25)return vec4(0.);vec3 t=textureLod(ca,vec2(clamp(q.x,.5,411.5)/412.,(w.z+v)/float(textureSize(ca,0).y/2)),0.).rgb;float d=(t.r-.5)*12.,a=clamp(d/px.x+.5,0.,1.);if(a<=0.)return vec4(0.);
 float e=0.;if(c.w>0.){float u=textureLod(ca,vec2(clamp(q.x,.5,411.5)/412.,(w.z+min(v+2.6,c.y-.3))/float(textureSize(ca,0).y/2)),0.).r;float W=1.75*ss(.16,.62,vn(p.x*.038+float(i)*9.+3.))*(.75+.5*vn(p.x*.17+float(i)*5.));e=a*(1.-ss(.2,1.5,(u-.5)*12.))*clamp((W-d)/px.x+.5,0.,1.)*step(.08,W);}return vec4(a,a*t.g,a*t.b,e);}
/* fit: the page may ask for more sky over the hills (fit.x dp) and for another foot (from fit.y on the sheet is read from fit.z, fit.w dp for one). fith = height of the canvas in dp */
void main(){vec2 uv=vec2(gl_FragCoord.x,size.y-gl_FragCoord.y)/size;{float y=uv.y*fith,c=fit.x<0.?y-fit.x:y<60.?y:y<150.+fit.x?60.+(y-60.)*90./(90.+fit.x):y-fit.x;if(y>fit.y+(fit.z>740.?(vn(uv.x*31.)-.5)*5.+(vn(uv.x*137.)-.5)*3.:0.))c=fit.z+(y-fit.y)*fit.w;uv.y=clamp(c/892.,0.,.9999);}vec2 p=uv*vec2(412.,892.);
 // when the picture itself changes, the new one comes in behind the rain front: a slanted ragged edge, never a fade
 if(curt.x!=0.){float e=p.x+(p.y-446.)*curt.z*-1.+(vn(p.y*.035)-.5)*46.+(vn(p.y*.21)-.5)*14.,z=mix(-330.,760.,curt.y);if((curt.x>0.)==(e>z))discard;}
 float hv=0.,ft=foot.x>0.?ss(foot.x-6.,foot.x+6.,p.y+(vn(p.x*.09)-.5)*16.):0.;vec4 G=texture(gr,uv),C0=texture(c0,uv),C1=texture(c1,uv),C2=texture(c2,uv),PA=texture(pa,uv);G=vec4(G.rg*1.6,(G.b-.5)*4.,(G.a-.5)*12.);
 if(hill.x!=0.&&C0.g+C0.r>.001&&p.y<436.){float e=p.x+(436.-p.y)*hill.z+(vn(p.y*.05)-.5)*40.+(vn(p.y*.31)-.5)*12.,b=hill.x>0.?ss(hill.y+26.,hill.y,e):ss(hill.y,hill.y+26.,e);hv=b*(1.-C2.a);C0.r+=C0.g*b*(1.-C1.r)*ss(434.,408.,p.y+(vn(p.y*.6)-.5)*5.+(vn(p.x*.02)-.5)*9.);C0.g*=1.-b;}
 // ---- the front leans: by the height over its root, in steps
 float st=wnd.y,gu=vn(p.x*.018-st*.55+3.)+.4*vn(p.x*.021-st*.9+p.y*.004),q=gu*wnd.w,lean;
 if(slope==1){float w=1.-ss(690.,800.,p.y+(p.x-206.)*.12);lean=wnd.x*q*w*(1.+.5*sin(p.y*.09+p.x*.05));}
 else{float h=max(0.,772.-p.y)/400.;lean=(wnd.z+wnd.x*q)*h*(.25+.75*h);}
 vec2 ur=uv-vec2(lean/412.,0.);vec4 R=texture(bR,ur)*1.275,IR=texture(iR,ur)*255.;float sil=lean==0.?C2.b:texture(c2,ur).b;if(slope==1)C2.xy=mix(C2.xy,texture(c2,ur).xy,1.-ss(690.,800.,p.y));
 if(slope==0){float w=C2.x*ss(796.,803.,p.y+G.b*2.);C2.y+=w;C2.x-=w;}
 vec4 W=texture(bW,uv)*1.275,IW=texture(iW,uv)*255.;
 if(hv>0.&&p.y<440.){if(int(IW.r+.5)==int(hill.w))W.r*=1.-hv;if(int(IW.g+.5)==int(nearw.w))W.g*=1.-hv;}
 // ---- the water: the cuts of the current and the pale combs step sideways
 float row=floor(p.y*.45),mv=misc.x*(floor(h1(row+floor(st*.5))*3.)-1.)*1.1;int kid=int(IW.r+.5);float ck=misc2.x;
 if(mv!=0.&&C0.b>.2){vec2 um=uv-vec2(mv/412.,0.);if(kid==int(ck)&&ck>0.){W.r=0.;}vec4 a=texture(bW,um)*1.275,b=texture(iW,um)*255.;if(int(b.r+.5)==int(ck)&&a.r>W.r){W.r=a.r;kid=int(ck);}if(C2.x+C2.y<.02&&slope==0)C0.a=texture(c0,um).a;}
 vec4 FG=texture(fg,uv);float solid=max(C2.a,FG.r);
 // ---- smoke, one of four cuts
 vec4 S=vec4(0.);if(smk.w>=0.){vec2 b=(p*2.-vec2(596.,770.))/vec2(228.,150.);if(b.x>0.&&b.y>0.&&b.x<1.&&b.y<1.)S=texture(sm,(b+vec2(smk.z,smk.w))/4.)*1.275;float q=smk.y>.5?b.x:1.-b.y,e=smk.x*1.12+.05*sin(b.x*31.+b.y*23.);if(q>e)S=vec4(0.);}
 if(slope==1&&int(IR.r+.5)==int(foot.y))R.r*=ft*(1.-.5*ss(806.,872.,p.y));
 float back=(1.-sil)*(1.-S.r)*(1.-FG.r); // what is left of the world behind reeds and smoke
 float wash=1.;float str=un8b(textureLod(tS,vec2((p.x*.6667+.5)/512.,(floor(p.y*2.4)+.5)/4096.),0.).r);
 // ---- sky and everything that hangs in it
 float sky=C0.r*back,sd=0.,md=0.,wa=C0.b*back;
 vec4 kp=T(kid,0);float key=W.r*(1.-sil)*(1.-S.r)*min(kp.a,1.2);
 int kr=int(IR.r+.5);float kf=R.r*min(T(kr,0).a,1.2);bool fr=kf>=key;vec4 kI=fr?T(kr,0):kp;float un=max(key,kf);if(S.g>un){un=S.g;kI=T(63,2);}float kl=un;
 float bare=0.;
 if(sky>.003){vec2 cb=nb>0?cloudbars(p,str):vec2(0.);vec4 cq[3];float ko=0.,mc=0.,ov=min(1.,cb.x*sky2.w*1.3);for(int i=0;i<nc;i++){cq[i]=cutcloud(i,p,G.b);if(cv[i].z>.5){cq[i].x*=cv[i].x;cq[i].yz*=1.-mc;mc=max(mc,cq[i].x);}float cs=cq[i].x*(cv[i].z>.5?1.:min(1.,cv[i].x*1.6));ov=max(ov,cs);ko=max(ko,cs);}
  if(sunp.z>0.)sd=disc(p,sunp.xyz)*sky*sunp.w*(1.-ov);
  if(moonp.z>0.){float d=disc(p,moonp.xyz);if(d>0.){vec2 e=(p-moonp.xy)/moonp.z;float ph=moonp.w,x=sqrt(max(0.,1.-e.y*e.y));float lit=ph<.5?e.x-x*(1.-4.*ph):-(e.x-x*(4.*ph-3.));d*=ph>.98&&ph<1.02?1.:clamp(.5+lit*moonp.z/px.x,0.,1.);}md=d*sky*glt.w*(1.-ov);}
  if(sky2.x>0.){vec2 c=p/vec2(31.,27.),i=floor(c);float a=h2(i),b=h2(i+7.3),e=h2(i+3.7),z=h2(i+11.1);if(z<sky2.x*1.05*ss(.38,.74,vn(i.x*.33+i.y*.57+2.7)*.6+vn(i.x*.21-i.y*.44+31.)*.4)*ss(372.,230.,p.y)*(moonp.z>0.?ss(46.,150.,length(p-moonp.xy)):1.)*(p.y<206.&&p.x<330.?.45:1.)){vec2 d=(fract(c)-.12-vec2(a,b)*.76)*vec2(31.,27.);float r=.48+.80*e*e*e;bare=(1.-ov)*clamp((r-max(abs(d.x)*.86+abs(d.y)*.5,abs(d.y)*.9))/px.x+.5,0.,1.)*sky;}}
  bare=max(bare,md);float hs=1.-max(bare,sd);vec3 K;float m;
  m=pull(0,0,p,G,nk[0].x,K);layg(K,press(m)*sky*hs,G.r);m=pull(0,1,p,G,nk[0].x,K);layg(K,press(m)*sky*hs*(1.-ko),G.g);m=pull(0,2,p,G,nk[0].x,K);layg(K,press(m)*sky*hs*(1.-ko),G.r);m=pull(0,3,p,G,nk[0].x,K);layg(K,press(m)*sky*hs*(1.-ko),G.g);
  lay(T(60,2).rgb,PA.a*T(60,2).a*sky);
  if(sunp.z>0.)lay(T(58,2).rgb,sd*(.94+.06*G.r));if(moonp.z>0.)lay(T(59,2).rgb,md);
  if(sky2.y>0.){vec2 cu=vec2(uv.x,uv.y-sky2.z/892.);cu.y=abs(cu.y);vec4 c=texture(cd,cu)*1.275*step(cu.y,.462);float cw=sky*hs*sky2.y*(1.-mc);layg(T(56,2).rgb,press(c.r)*cw,G.r);layg(T(57,2).rgb,press(c.g)*cw,G.g);}
  if(nb>0){vec2 b=cb*sky*hs;layg(T(50,2).rgb,b.x*sky2.w,G.r);float l=b.y*T(49,2).a;if(l>0.){D*=1.-.75*l;dT*=1.-.75*l;lay(T(49,2).rgb,l);}}
  for(int i=0;i<nc;i++){vec4 c=cq[i];if(c.x<=0.)continue;float b=sky*hs*cv[i].x;vec4 a=T(i*3,3),k=T(i*3+1,3),l=T(i*3+2,3);layg(a.rgb,press(c.z*a.a)*b,G.r);layg(k.rgb,press(c.y*k.a)*b,G.g);float e=c.w*l.a*sky*hs;if(e>0.){D*=1.-.8*e;dT*=1.-.8*e;lay(l.rgb,e);}}
 }
 // ---- the ground, region by region
 float gl=0.,gm=0.,lw=0.;if(wa>.003){if(glt.x>0.)gl=glt.x*path(p,sunp.x,sunp.z*1.0,floor(st*.5));if(glt.y>0.)gm=glt.y*path(p,moonp.x,moonp.z*.85,floor(st*.5)+4.);
  float y=p.y-508.;if(misc.w>0.&&y>0.&&y<54.){float n=floor(y/2.6),f=fract(y/2.6),h=h1(n+20.),u=abs(p.x-315.-(h-.5)*5.-(floor(h1(n*3.+floor(st*.5))*3.)-1.)*misc.x)/(2.+4.5*h1(n+41.));lw=misc2.z*ss(0.,.2,(.30-.10*y/54.)*sqrt(max(0.,1.-u*u))-abs(f-.5))*step(.15,h1(n*2.3))*(1.-y/70.);}
  gl*=1.-solid;gm*=1.-solid;lw*=1.-solid;}
 float gb=1.-max(max(gl,gm),lw);if(!fr&&kid==int(ck)&&S.g<=.0){un*=gb;kl*=gb;}
 float gq=G.g,gf=G.r;
#define REGION(rr,cov,ca,fb,fn,tk) {float a=cov;if(a>.003){vec3 K;for(int k=0;k<=tk;k++){float v=pull(rr,k,p,G,nk[rr].x,K);if(v!=0.){v=(v>0.?press(v):v)*a*(k==tk?fn:k==1?ca*fb:fb);float g=(k&1)==0&&!(rr==8&&slope==1)||rr==6&&k!=1?G.r:G.g;dT+=dot(K,LP)*v;D+=K*v*g;if(k==tk)N+=K*v*g;}}}}
 float spare=C0.a*step(.5,1.-C0.b)*back,cg=C0.a*float(1-slope),sb=slope==1?1.:back,un2=(1.-C2.r)*(1.-C2.g),lb=slope==1?min(1.,C0.a*1.05)*step(720.,p.y)*ft:0.;
 float gap0=1.-min(1.,(C0.r+C0.g+C0.b+C1.r+C1.g+C1.b+C1.a+C2.r+C2.g)*1.06),far0=gap0*step(p.y,434.)*(1.-solid);
 float hf=ss(406.,428.,p.y+str*1.8);REGION(1,C0.g*back,1.,1.,(1.-C1.r)*(1.-hf),1)
 {float a=max(min(1.,C0.g*1.22)*back*(1.-C1.r),far0)*hf;if(a>.003){vec3 K;float v=pull(2,2,p,G,.6,K)*a;if(v!=0.){layg(K,v,G.r);N+=K*v;}}} // the foot of the hills goes over into the tone of the plain, no edge between them
 REGION(2,C1.r*back,1.,1.,1.,2) REGION(3,C1.g*back,1.,1.,1.,2) REGION(4,C1.b*back,1.,1.,1.,2) REGION(5,C1.a*back,1.,1.,un2,2)
 REGION(6,wa*gb,1.,1.-cg,1.-.4*cg,3)
 REGION(7,C2.r*sb,1.-spare,1.,1.,2) REGION(9,(slope==1?max(C2.r,sil):0.),1.,1.,1.,1) REGION(8,C2.g*(slope==1?1.-lb*foot.z:1.-sil),1.-(slope==1?0.:spare),1.,(slope==1?0.:1.-C2.r),4)
 if(nearw.x>0.&&wa>.003&&p.y>520.){float d=texture(cd,uv).b*64.,t=clamp((d+G.b*1.3)/nearw.z,0.,1.),v=(nearw.y+(nearw.x-nearw.y)*pow(1.-t*t*(3.-2.*t),1.3))*wa*gb*ss(520.,560.,p.y);layg(T(48,3).rgb,press(v),G.r);}
 if(wa>.003){lay(T(47,2).rgb,gl*wa);lay(T(46,2).rgb,gm*wa);lay(T(55,2).rgb,lw*wa);}
 // ---- flat blocks
 float bw=(1.-sil)*(1.-S.r),lm=0.,dkx=0.,ln=0.;
 for(int i=1;i<4;i++){float g=W[i];if(g>.004){int id=int(IW[i]+.5);vec4 k=T(id,0);if(id==int(T(0,1).x)||id==int(T(0,1).y)||id==int(T(0,1).z))lm=max(lm,min(g*1.1,1.)*bw);if(id==int(T(0,1).w)&&id>0)ln=max(ln,min(g*1.1,1.)*bw);lay(k.rgb,g*k.a*bw);}
  g=R[i];if(g>.004){vec4 k=T(int(IR[i]+.5),0);lay(k.rgb,g*k.a);}}
 if(S.b>.004)lay(T(61,2).rgb,S.b*T(61,2).a*(1.-sil));
 // the dark of the hour lies over the things too: walls, boat and reeds are no paper at night
 {float gap=gap0*step(434.,p.y)*back;vec3 K;float v=pull(10,0,p,G,.6,K);if(v!=0.){float wy=step(133.,p.x)*step(p.x,mix(150.,198.,step(547.,p.y)))*ss(535.5,537.,p.y)*(1.-ss(594.,598.,p.y));dkx=misc2.y*(1.-wy)*min(1.,v)*max(solid*bw,slope==0?sil:0.);v*=(1.-ln)*(1.-.42*wy)*clamp(max(gap,max(max(solid*bw,slope==0?sil:0.),S.r*.42*(1.-sil))),0.,1.)*(1.-lm*misc.w);layg(K,v,G.r);N+=K*v;}}
 // the moon on ridge, rail, gunwale and blade: a sliver the knife left, just inside the line
 if(misc2.w>.02){vec2 a=vec2(sign(moonp.x-p.x)*.45/412.,-1./892.);float up=solid*(1.-texture(c2,uv+a*2.1).a)*texture(c2,uv+a*.95).a*bw;
  up*=.55*misc2.w*step(.33,vn(p.x*.16+p.y*.11));if(up>0.){D*=1.-.8*up;N*=1.-.8*up;dT*=1.-.8*up;un*=1.-.6*up;kl*=1.-.6*up;}}
 // ---- mist: paper left uninked. its body is a field of level tongues (blocks/mist.py): a says how much of it lies there, so it rises, tears and goes by its own shape. cut below, wiped above
 float F=0.;if(p.y>330.&&p.y<668.&&mst[0].z+mst[1].z+mst[2].x>0.){float A=mix(max(0.,mst[2].x-.4)/.6*ss(424.,440.,p.y),mst[2].x,ss(447.,455.,p.y));for(int i=0;i<2;i++){vec4 m=mst[i];if(m.z>0.)A=max(A,m.z*ss(1.5,.55,abs(p.y-m.x)/m.y));}
  float t0=texture(cd,uv).a,z=t0-(1.-A)*.98-.005-(1.-ss(0.,.15,A))*.19*vn(p.y*.30+vn(p.x*.021)*1.7);F=A<.004?0.:ss(0.,.36,z+G.b*.030*ss(0.,.08,t0));}
 F*=(1.-S.r)*(1.-solid*(1.-.62*ss(505.,536.,p.y+str*.6)*step(p.x,276.)));F*=1.-FG.r*ss(598.,604.,p.y);if(F>.004){F*=(1.-sil)*(1.-min(1.,1.1*max(max(C2.r,C2.g),p.y>590.?C1.a:0.)));vec4 m=T(48,2);D*=1.-F;N*=1.-F;dT*=1.-F;lay(m.rgb,F*m.a);float kk=1.-.80*ss(.15,.95,F);un*=kk;kl*=kk;}
 // ---- the lamp: bare paper with one warm ink, and its light on the ground before the door. by day the same block is black
 {float a=max(lm*misc.w,ln);vec4 l=T(55,2);D*=1.-a;dT*=1.-a;lay(l.rgb,a);un*=1.-.9*a;kl*=1.-.9*a;if(slope==0&&misc.w<.98)lay(T(57,2).rgb,lm*(1.-misc.w)*.9);
  if(misc.w>.05&&wa<.5){vec2 e=p-vec2(315.,500.);float w=6.5+1.15*e.y,x=(e.x+.35*e.y)/w,g=.72*misc.w*step(0.,e.y)*ss(1.,.93,abs(x)+.05*str)*ss(9.5,5.,e.y+str)*(1.-sil)*(1.-lm)*(1.-min(1.,wa*1.5));D*=1.-g;dT*=1.-g;lay(l.rgb,g);}}
 // ---- rain far off lies behind the things, the near strokes in front of all. some strokes are ink, some are paper
 float pr=0.;if(misc.z>0.){vec4 r=texture(rn,uv);float a=max(r.r*(1.-max(solid,sil))*.84,r.g);pr=max(r.b*(1.-max(solid,sil))*.84,r.a);if(a>un){un=a;kI=T(62,2);kl=a;}}
 // ---- the key lies over all: black hides the colour under it
 un=min(1.,un);float U=dT;vec3 Dk=D*(un>.97?0.:1.-.74*un);float t=dT*(1.-un);
 if(pr>0.){Dk*=1.-.78*pr;t*=1.-.78*pr;kl*=1.-.78*pr;U*=1.-pr;}
 float w=un<1.?1.+.20*(1.-un):1.;Dk+=kI.rgb*kl*vec3(2.-w,1.,w)+N*un*.55;t+=dot(kI.rgb,LP)*kl;
 if(U>0.&&un>0.){float f=1.+.30*min(.6,U)*un/max(.3,t)*1.6;Dk*=f;t*=f;}
 float k0=misc.y+.62*dkx+(U>0.?.11*min(.7,U)*un:0.);if(t>k0)Dk*=(k0+.215*(1.-exp((k0-t)/.215))+.03*(t-k0))/t; // a sheet takes only so much ink
 float mm=PA.r/2.5+.8,wm=(PA.g-.5)/4.,hr=PA.b;
 o=vec4(paper*tint*exp(-Dk)*vec3(mm,mm-hr*.02-wm*.12,mm-hr*.05+wm*.75),1.);}`;
/* rain: every stroke is a ruled cut with long facets, a point where it starts, blunt where it stops */
const RVS=`#version 300 es
precision highp float;layout(location=0)in vec4 a;layout(location=1)in vec4 b;uniform vec4 u;uniform float u2,u3;uniform vec2 v;out vec4 k;out vec2 dw;
float h(float n){return fract(sin(n*12.9898)*43758.5453);}
void main(){int s=gl_VertexID>>1;float e=float(gl_VertexID&1)*2.-1.,f0=float(s)/9.,f=f0<.35?f0*f0*.9:mix(.110,1.,(f0-.35)/.65),id=b.w,P=560.,two=float(gl_InstanceID&1)*P;
 float sl=u.y*(46.+30.*h(id+3.)),y0=a.z,y1=a.w,d=mod(sl+(u.y>0.?h(id*1.71+2.)*P:0.),P)-two,lo=max(y0+d,a.z-30.),hi=min(y1+d,max(a.w,760.));float vis=step(b.z,u.z)*step(u3,a.x+u.x*a.y*(352.-470.)+(h(id*2.3+1.)-.5)*22.);if(two>0.&&u.y==0.)vis=0.;if(hi-lo<8.)vis=0.;
 float jx=u.y>0.?(h(id+floor(u.y)*7.)-.5)*9.:0.,y=mix(lo,hi,f),t=u.x*a.y,x=a.x+jx+t*(y-470.),len=(hi-lo)*sqrt(1.+t*t),q=f*len;
 float w=b.x*.5*min(1.,min(.16+q/34.,max(.10,(len-q)/min(abs(b.y),len))))*(.86+.26*h(id*3.+float(s)))*u.w;vec2 n=normalize(vec2(1.,-t));w=max(w,.05);float hw=w+1.2/v.x;dw=vec2(e*hw,w)*v.x;vec2 z=vec2(x,y)+n*e*hw;
 gl_Position=vis>0.?vec4(z.x/412.*2.-1.,z.y/892.*2.-1.,0.,1.):vec4(2.,2.,0.,1.);float wh=step(fract(id*.7548+.31),u2);k=vec4(b.y>0.?0.:1.,b.y>0.?1.:0.,0.,0.);if(wh>.5)k=vec4(0.,0.,k.x,k.y);}`;
const RFS=`#version 300 es
precision highp float;in vec4 k;in vec2 dw;out vec4 o;void main(){o=k*clamp(min(dw.x+.5,dw.y)-max(dw.x-.5,-dw.y),0.,1.);}`;

/* ---------------------------------------------------------------- the press */
const REG=['hills','far','farm','meadow','sand','water','slope','foot','straw'],ROWS={sky:0,hills:1,far:2,farm:3,meadow:4,sand:5,water:6,slope:7,foot:8,straw:9,things:10};
const SLOT={sky:['top','mid','low','band'],hills:['body','tone'],far:['ground','wet','tone'],farm:['ground','wet','tone'],meadow:['ground','wet','tone'],sand:['ground','wet','tone'],water:['deep','light','band','tone'],slope:['ground','blue','tone'],foot:['ground','blue','ink','ink2','tone'],straw:['ground','tone'],things:['tone']};
const GROUP={sky:'sky',hills:'mist',far:'field',farm:'field',meadow:'field',sand:'foot',water:'water',slope:'foot',foot:'foot',straw:'foot',things:'things'},BARE={sky:1,water:1,things:1},PH=52,PW=128;
/* the colourist's clouds: they come in from the sides of the sheet, cut hard below, wiped away above. [side -1 left 1 right, y of the cut edge, reach, height of the wipe, comes at bars >=, drift share] */
const BARS=[[1,372,250,20,.06,.6],[-1,344,300,34,.14,.8],[1,306,210,30,.30,.9],[-1,262,190,40,.42,1],[1,214,330,64,.55,1.1],[-1,150,250,58,.66,1.2],[1,92,300,70,.78,1.2],[-1,398,150,12,.24,.5]];
class LivePress{
 static async open(canvas,o={}){const p=new LivePress();Object.assign(p,{canvas,o,live:false,fps:7,step:0,playing:false});p.B=o.blocks||window.PRESS_BLOCKS;p.SC=p.B.scene;p.def={calm:p.defaults('calm'),storm:p.defaults('storm')};
  const gl=o.noGL?null:canvas.getContext('webgl2',{alpha:false,antialias:false,preserveDrawingBuffer:!!o.keep,powerPreference:'low-power'});
  if(!gl||gl.getParameter(gl.MAX_TEXTURE_IMAGE_UNITS)<16){p.fallback();return p}
  p.gl=gl;try{await p.build();p.live=true}catch(e){console.error('press',e);p.fallback()}
  canvas.addEventListener('webglcontextlost',e=>{e.preventDefault();p.live=false;cancelAnimationFrame(p.raf);p.fallback()});return p}
 /* no graphics chip: finished pictures, the nearest one */
 fallback(){this.live=false;if(this.o.lost)return this.o.lost(this);const im=this.img=this.img||new Image();im.className=this.canvas.className;im.style.cssText=this.canvas.style.cssText;im.alt='';if(this.canvas.parentNode)this.canvas.replaceWith(im);if(this.last)this.print(...this.last)}
 /* everything a light may leave out, as the approved picture has it. Names: blocks/list.json, wipes: group > region.pull */
 defaults(k){const S=this.SC[k],st=k==='storm',D={set:k,paper:S.paper.slice(),inks:{},wipes:{},sun:{a:0,x:0,y:0,r:20,ink:[205,92,58],path:{a:0,ink:[230,180,110]}},moon:{a:0,x:0,y:0,r:20,phase:.5,ink:[238,230,204],path:{a:0,ink:[226,222,200]}},stars:0,lamp:{a:0,water:0,ink:[236,190,104]},
   rain:{amount:st?.55:0,angle:37.2348,ink:[50,53,56],white:0},cloud:{s:st?1:0,shift:0,bars:0,x:0,amount:1,bar:[120,122,118],lit:[220,150,110,0],ink:S===this.SC.storm?S.cloud.black.ink:[60,56,48],grey:st?S.cloud.grey.ink:[109,103,89]},mist:{},wind:{mph:st?38:4},deep:0,life:{}};
  for(const n in S.blocks)D.inks[n]=[...S.blocks[n].ink,1];D.inks['smoke.key']=[60,56,48,1];D.inks['smoke.veil']=[108,105,95,1];
  for(const r in SLOT){const g=GROUP[r];for(const q of SLOT[r]){const w=S.pulls[r]?.[q];if(w)(D.wipes[g]??={})[BARE[r]?q:r+'.'+q]={...w}}}return D}
 fill(L){if(L._full)return L;const k=L.set||L.picture||'calm',D=this.def[k],o={_full:1,...D,...L,set:k,inks:{...D.inks,...L.inks},wipes:{}};for(const q of['sun','moon','lamp','rain','cloud','wind'])o[q]={...D[q],...(typeof L[q]==='object'?L[q]:{})};for(const g of new Set([...Object.keys(D.wipes),...Object.keys(L.wipes||{})]))o.wipes[g]={...D.wipes[g],...L.wipes?.[g]};
  for(const n in this.SC.alias||{}){const a=this.SC.alias[n];if(D.inks[n]&&!L.inks?.[n]&&L.inks?.[a])o.inks[n]=L.inks[a]}
  for(const n in L.inks||{})if(n.endsWith('.*')||n.startsWith('*.'))for(const b in D.inks)if(!L.inks[b]&&(n.startsWith('*')?b.endsWith(n.slice(1)):b.startsWith(n.slice(0,-1))))o.inks[b]=L.inks[n];return o}
 /* between two lights: numbers in a straight line, inks in OKLab by the weight of what each lays down. Two different pictures are never faded: the new one comes in behind a slanted front */
 mix(a,b,t){a=this.fill(a);if(!b||t<=0)return a;b=this.fill(b);if(t>=1)return b;const isInk=v=>Array.isArray(v)&&(v.length===3||v.length===4);
  const m=(x,y)=>{if(x==null)return y;if(y==null)return x;if(typeof x==='number')return typeof y==='number'?mix(x,y,t):y;if(isInk(x)&&isInk(y)){const c=mixInk(x,y,t);return x.length===4?c:c.slice(0,3)}if(typeof x==='object'){const o={},pull=x.y0!=null&&y.y0!=null,tx=pull&&Math.max(Math.abs(x.s),Math.abs(x.b||0)),ty=pull&&Math.max(Math.abs(y.s),Math.abs(y.b||0));for(const k of new Set([...Object.keys(x),...Object.keys(y)]))o[k]=pull&&k==='ink'?mixInk([...x.ink.slice(0,3),tx],[...y.ink.slice(0,3),ty],t).slice(0,3):pull&&!/^[sb]$/.test(k)&&!(tx&&ty)?(tx?x[k]:y[k]):m(x[k],y[k]);return o}return t<.5?x:y};
  if(a.set!==b.set){const o={...a,_full:1,turn:{to:b,t}};return o}const o=m(a,b);o._full=1;return o}
 K(c,s=1){return[0,1,2].map(i=>-Math.log(cl(c[i]/this.SC.calm.paper[i],.004,1.35))*s)}
 /* ------------------------------------------------ once */
 tex(w,h,data,f='RGBA8',flt='LINEAR',wrap='CLAMP_TO_EDGE'){const g=this.gl,t=g.createTexture(),[fmt,ty]={RGBA8:['RGBA','UNSIGNED_BYTE'],R8:['RED','UNSIGNED_BYTE'],RGBA32F:['RGBA','FLOAT']}[f];g.bindTexture(g.TEXTURE_2D,t);g.pixelStorei(g.UNPACK_ALIGNMENT,1);g.texImage2D(g.TEXTURE_2D,0,g[f],w,h,0,g[fmt],g[ty],data||null);for(const[a,b]of[['MIN_FILTER',flt],['MAG_FILTER',flt],['WRAP_S',wrap],['WRAP_T',wrap]])g.texParameteri(g.TEXTURE_2D,g['TEXTURE_'+a],g[b]);t.w=w;t.h=h;return t}
 async pic(n){const s=this.B.images[n];if(!s)return this.tex(1,1,new Uint8Array(4),'RGBA8','NEAREST');const m=s.match(/^data:([^;]+);base64,/),q=m&&atob(s.slice(m[0].length)),b=m?new Blob([Uint8Array.from(q,c=>c.charCodeAt(0))],{type:m[1]}):await(await fetch(s)).blob(),im=await createImageBitmap(b,{premultiplyAlpha:'none',colorSpaceConversion:'none'}),g=this.gl,t=g.createTexture();g.bindTexture(g.TEXTURE_2D,t);g.pixelStorei(g.UNPACK_PREMULTIPLY_ALPHA_WEBGL,false);g.pixelStorei(g.UNPACK_COLORSPACE_CONVERSION_WEBGL,g.NONE);g.texImage2D(g.TEXTURE_2D,0,g.RGBA8,g.RGBA,g.UNSIGNED_BYTE,im);const l=/cloud|smoke/.test(n)?g.LINEAR:g.NEAREST;for(const k of['MIN','MAG'])g.texParameteri(g.TEXTURE_2D,g['TEXTURE_'+k+'_FILTER'],l);g.texParameteri(g.TEXTURE_2D,g.TEXTURE_WRAP_S,g.CLAMP_TO_EDGE);g.texParameteri(g.TEXTURE_2D,g.TEXTURE_WRAP_T,g.CLAMP_TO_EDGE);t.w=im.width;t.h=im.height;im.close();return t}
 prog(vs,fs){const g=this.gl,p=g.createProgram();for(const[t,s]of[[g.VERTEX_SHADER,vs],[g.FRAGMENT_SHADER,fs]]){const h=g.createShader(t);g.shaderSource(h,s);g.compileShader(h);g.attachShader(p,h);p[t]=h}g.linkProgram(p);if(!g.getProgramParameter(p,g.LINK_STATUS))throw Error(g.getShaderInfoLog(p[g.VERTEX_SHADER])+g.getShaderInfoLog(p[g.FRAGMENT_SHADER])+g.getProgramInfoLog(p));p.u={};const n=g.getProgramParameter(p,g.ACTIVE_UNIFORMS);let un=0;g.useProgram(p);for(let i=0;i<n;i++){const a=g.getActiveUniform(p,i),k=a.name.replace('[0]',''),l=g.getUniformLocation(p,a.name);p.u[k]=l;if(a.type===g.SAMPLER_2D||a.type===g.SAMPLER_2D_ARRAY){g.uniform1i(l,un);(p.s??={})[k]=[un++,a.type===g.SAMPLER_2D?g.TEXTURE_2D:g.TEXTURE_2D_ARRAY]}}return p}
 bind(p,T){const g=this.gl;for(const k in p.s){g.activeTexture(g.TEXTURE0+p.s[k][0]);g.bindTexture(p.s[k][1],T[k])}}
 draw(p,T,out,w,h,set){const g=this.gl;g.useProgram(p);this.bind(p,T);const f=this.fb??=g.createFramebuffer();g.bindFramebuffer(g.FRAMEBUFFER,out?f:null);if(out){for(let i=0;i<3;i++)g.framebufferTexture2D(g.FRAMEBUFFER,g.COLOR_ATTACHMENT0+i,g.TEXTURE_2D,out[i]||null,0);g.drawBuffers(out.map((_,i)=>g.COLOR_ATTACHMENT0+i))}g.viewport(0,0,w,h);set&&set(p.u);g.drawArrays(g.TRIANGLE_STRIP,0,4)}
 /* slow noises on a lattice of 8 dp: layer 0 for the small blocks, 1 the sheet, then one for every plank of a wipe */
 lattice(k,planks){const S=this.SC[k],sd=S.seed,w=55,h=115,n=planks.length+2,A=new Float32Array(w*h*4*n),sk=(x,y)=>(noise(x*.09+sd*3,y*.075)-.5)*.10+(noise(x*.30,y*.26+sd)-.5)*.045;
  const hr=rnd(sd*61+3);for(let i=0;i<30;i++){hr();hr();hr();const lo=i<7;lo?hr():(hr(),hr());hr();hr();hr();for(let j=0;j<8;j++)hr()}const ta=hr()*6.28,tc=Math.cos(ta)*.016,ts=Math.sin(ta)*.016;
  for(let y=0;y<h;y++)for(let x=0;x<w;x++){const i=(y*w+x)*4;A[i]=(noise(x*.13+5,y*.17)-.5)*1.5+(noise(x*.34,y*.40+5)-.5)*.9+(noise(x*.03+5,y*.42)-.5)*.5;A[i+1]=(noise(x*.14,y*.2+5)-.5)*3.2;A[i+2]=sk(x,y);
   const j=i+w*h*4;A[j]=tc*(x/26-1)+ts*(y/56-1)+(noise(x*.055+sd,y*.05)-.5)*.095+(noise(x*.15,y*.13+sd)-.5)*.040+(noise(x*.5+sd,y*.45)-.5)*.012;A[j+1]=(noise(x*.045,y*.04+sd*5)-.5)*.060+(noise(x*.2+sd,y*.17)-.5)*.016;const f=(noise(x*.055+sd,y*.05)-.5)*.080+(noise(x*.15,y*.13+sd)-.5)*.040+(noise(x*.5+sd,y*.45)-.5)*.012,t=cl((y*8+10)/80);A[j+2]=k==='calm'?cl((.014+f)/.21)*t*t*(3-2*t):0;
   planks.forEach((m,q)=>{const z=i+w*h*4*(q+2),c=m.ch,s=m.sd;A[z]=(noise(x*.13+s,y*.17)-.5)*c.m*1.5+(noise(x*.34,y*.40+s)-.5)*c.m*.9+(noise(x*.03+s,y*.42)-.5)*c.m*.5+sk(x,y);A[z+1]=(noise(x*.14,y*.2+s)-.5)*3.2;A[z+3]=(noise(x*.16+s,y*.22)-.5)*7+(noise(x*.5,y*.5+s)-.5)*2.6})}
  const g=this.gl,t=g.createTexture();g.bindTexture(g.TEXTURE_2D_ARRAY,t);const H=new Uint16Array(A.length),f32=new Float32Array(1),u32=new Uint32Array(f32.buffer);for(let i=0;i<A.length;i++){f32[0]=A[i];const v=u32[0],e=(v>>>23&255)-112;H[i]=v>>>16&0x8000|(e<=0?0:e<<10|v>>>13&1023)}g.texImage3D(g.TEXTURE_2D_ARRAY,0,g.RGBA16F,w,h,n,0,g.RGBA,g.HALF_FLOAT,H);for(const a of['MIN_FILTER','MAG_FILTER'])g.texParameteri(g.TEXTURE_2D_ARRAY,g['TEXTURE_'+a],g.LINEAR);g.texParameteri(g.TEXTURE_2D_ARRAY,g.TEXTURE_WRAP_S,g.MIRRORED_REPEAT);g.texParameteri(g.TEXTURE_2D_ARRAY,g.TEXTURE_WRAP_T,g.MIRRORED_REPEAT);return t}
 async tiles(){const t0=performance.now();const src=`const rnd=${rnd};const TW=512,TH=4096,N=512,M=511;const makeTiles=${makeTiles};const T=makeTiles(),o={};for(const k in T){const a=T[k],n=k==='D'||k==='G',u=new Uint8Array(a.length);for(let i=0;i<a.length;i++)u[i]=Math.max(0,Math.min(255,Math.round(n?a[i]*255:a[i]*31.875+128)));o[k]=u}postMessage(o,Object.values(o).map(a=>a.buffer))`.replace("document.createElement('canvas')","new OffscreenCanvas(n,n)");
  const T=await new Promise((ok,no)=>{let w;try{if(typeof OffscreenCanvas==='undefined')throw 0;w=new Worker(URL.createObjectURL(new Blob([src],{type:'text/javascript'})))}catch(e){return no(e)}w.onmessage=e=>{ok(e.data);w.terminate()};w.onerror=no}).catch(()=>{const T=makeTiles(),o={};for(const k in T)o[k]=Uint8Array.from(T[k],v=>cl(Math.round(k==='D'||k==='G'?v*255:v*31.875+128),0,255));return o});
  const r={};for(const k in T){const h=T[k].length===512*4096?4096:T[k].length===1<<20?1024:512,w=T[k].length/h;r['t'+k]=this.tex(w,h,T[k],'R8','LINEAR','REPEAT')}this.tTiles=performance.now()-t0;return r}
 /* once: programs, planks, what both cuttings share. The cuttings themselves come and go: need(k) builds one, drop(k) lets it go */
 async build(){const g=this.gl,t0=performance.now(),{SC,B}=this;g.getExtension('EXT_color_buffer_float');const c=SC.clouds;
  const[T,...P]=await Promise.all([this.tiles(),...['smoke','clouds','fig_load','fig_id','fig_shape'].map(n=>this.pic(n))]);[this.smoke,this.ca,this.fl0,this.fi,this.fs]=P;this.T=T;this.tS=T.tS;this.black=this.tex(1,1,new Uint8Array(4),'RGBA8','NEAREST');
  this.pg={pk:this.prog(VS,INKF),pi:this.prog(VS,IDF),pc:this.prog(VS,COVF),pg:this.prog(VS,GRF),pp:this.prog(VS,PAF),pm:this.prog(VS,MAPF)};this.pf=this.prog(VS,FRAME);this.pr=this.prog(RVS,RFS);this.pfig=this.prog(VS,FIGF);this.vao=g.createVertexArray();g.bindVertexArray(this.vao);this.set={};this.wait={};
  this.palData=new Float32Array(PW*PH*4);this.pal=this.tex(PW,PH,this.palData,'RGBA32F','NEAREST');
  // rain: the strokes of the approved storm; each has a rank, so that less rain is fewer strokes, not paler ones
  const R=SC.storm.rain,b=[];R.lines.forEach((l,i)=>{const rk=(i*.618034)%1;for(let j=0;j<2;j++)b.push(l[0],l[1],l[2],l[3],l[4],(l[5]?1:-1)*(l[6]||40),rk*.53+.01,i)});for(const[i,l]of R.lines.entries()){const rk=(i*.618034+.3)%1;for(let j=0;j<2;j++)b.push(l[0]+4.6+3*((i*.382)%1),2-l[1],Math.max(190,l[2]-40),Math.min(790,l[3]+26),l[4]*.9,(l[5]?1:-1)*(l[6]||40),.56+.43*rk,i+101)}this.nr=R.lines.length*4;const vb=g.createBuffer();this.rv=g.createVertexArray();g.bindVertexArray(this.rv);g.bindBuffer(g.ARRAY_BUFFER,vb);g.bufferData(g.ARRAY_BUFFER,new Float32Array(b),g.STATIC_DRAW);for(const i of[0,1]){g.enableVertexAttribArray(i);g.vertexAttribPointer(i,4,g.FLOAT,false,32,i*16);g.vertexAttribDivisor(i,1)}g.bindVertexArray(this.vao);
  await this.need(this.o.first||'storm');if(this.o.swap==null)await this.need(this.o.first==='calm'?'storm':'calm');this.tBuild=performance.now()-t0}
 /* the two cuttings are never wanted together but near the change. With o.swap (the hour of the change) the other one is built when the hour comes within 3.5 of it and dropped beyond 5 */
 tend(L){const w=this.o.swap;if(w==null||L.h==null)return;const d=Math.abs(L.h-w),k=L.h<w?'calm':'storm';if(d<3.5&&!this.set[k])this.need(k);else if(d>5&&this.set[k])this.drop(k)}
 drop(k){const g=this.gl,o=this.set[k];if(!o)return;delete this.set[k];const z=v=>{if(v instanceof WebGLTexture)g.deleteTexture(v);else if(Array.isArray(v))v.forEach(z)};Object.values(o).forEach(z)}
 need(k){if(this.set[k])return Promise.resolve();return this.wait[k]??=this.cutting(k).then(o=>{this.set[k]=o;delete this.wait[k]},e=>{delete this.wait[k];throw e})}
 async cutting(k){const g=this.gl,{SC,B,T,pg}=this,S=SC[k],own=n=>n.startsWith(k+'_'),names=Object.keys(B.images).filter(own),I={},none=this.black,t0=performance.now();
  // every step in a turn of its own, so that a swipe goes on while the wood is made ready
  const rest=()=>new Promise(r=>setTimeout(r,0));for(const n of names)I[n]=await this.pic(n);
  const[W,H]=S.size,q=this.o.grain||1,planks=[],rows=new Float32Array(24*4*200),put=(row,m)=>{const c=m.ch,i=row*24*4;rows.set([...m.n,m.sd,m.cx,m.cy,m.flat,c.s,c.p,c.h,c.k,c.a*Math.PI/180,c.q,c.f,c.m,c.g,c.d,c.o,c.b,Math.tan(cl(m.ang,-.05,.05)),c.qz||1,m.fleck,c.w],i)};
   for(const n in S.blocks)if(S.blocks[n].meta)put(S.blocks[n].id,S.blocks[n].meta);
   const rg=new Float32Array(40),rh=new Float32Array(40),rs=new Float32Array(40),nk=new Float32Array(40);const TOP={sky:-16,hills:360,far:414,farm:428,meadow:465,sand:590,water:420,slope:600,foot:715,straw:575};
   for(const r in ROWS){const pl=S.planks[r];if(!pl)continue;const v=Object.values(pl),st=k==='storm',a=r==='water'?pl.deep:st&&r==='sky'?S.cloud.grey.meta:v[0],b=r==='water'?pl.light||pl.deep:st&&r==='sky'?S.cloud.black.meta:st&&r==='slope'?S.planks.foot.ink:v[1]||v[0],i=ROWS[r]*4,e=r==='water'&&pl.band||st&&(r==='slope'||r==='straw')&&S.planks.foot.ink||(r==='slope'||r==='foot')&&pl.blue||r==='sky'&&v[0]||a;const ix=[a,b,e].map(m=>{let j=planks.indexOf(m);if(j<0){j=planks.push(m)-1;put(130+j,m)}return j});rs.set([130+ix[2],2+ix[2],r==='water'&&pl.band?-.0875:0,r==='water'&&pl.band?120:206],i);rg.set([130+ix[0],130+ix[1],2+ix[0],2+ix[1]],i);const c=e.ch;rh.set([TOP[r],3*cl(.45+.55*Math.max(c.p,.35)/.85,.5,1.5),c.w,0],i);nk.set([c.w,0,0,0],i)}
   await rest();const lat=this.lattice(k,planks),tab=this.tex(24,200,rows,'RGBA32F','NEAREST'),X={...T,tab,lat},o={nk},A=(w=W,h=H)=>this.tex(w,h,null),px=u=>g.uniform2f(u.px,412/W,892/H),at0=u=>u.off&&g.uniform2i(u.off,0,0);await rest();
   o.c=[A(),A(),A()];this.draw(pg.pc,{iA:I[k+'_a'],iB:I[k+'_b'],iC:I[k+'_c'],iD:I[k+'_d']},o.c,W,H,at0);
   for(const f of['W','R']){o['b'+f]=A();this.draw(pg.pk,{...X,iL:I[`${k}_${f}_load`],iI:I[`${k}_${f}_id`],iT:I[k+'_third']||none,iU:I[k+'_third_id']||none},[o['b'+f]],W,H,u=>{px(u);at0(u);g.uniform1i(u.front,f==='R'?1:0)});o['i'+f]=this.tex(W,H,null,'RGBA8','NEAREST');this.draw(pg.pi,{iI:I[`${k}_${f}_id`],iU:I[k+'_third_id']||none},[o['i'+f]],W,H,u=>{at0(u);g.uniform1i(u.front,f==='R'?1:0)});await rest()}
   // the other hills of this place: a strip of the three sheets they are on, kept beside the first one ; turn(o,v) lays one or the other in
   if(S.hills||S.trees){const[y0,h]=S.hills||S.trees,all=!!S.trees,cs=all?o.c:[o.c[0]];const cp=t=>{const n=this.tex(W,h,null,'RGBA8','NEAREST');this.copy(t,0,y0,n,0,0,W,h);return n},src=[...cs,o.bW,o.iW];o.src=src;o.strip=[src.map(cp)];
    const mk=(p,T,set)=>{const n=this.tex(W,h,null,'RGBA8','NEAREST');this.draw(p,T,[n],W,h,u=>{px(u);g.uniform2i(u.off,0,y0);set&&set(u)});return n},fr=u=>g.uniform1i(u.front,0),V=n=>I[`${k}_v_${n}`]||none;
    const ct=cs.map(()=>this.tex(W,h,null,'RGBA8','NEAREST'));this.draw(pg.pc,{iA:V('a'),iB:V('b'),iC:V('c'),iD:V('d')},ct,W,h,at0);o.strip.push([...ct,mk(pg.pk,{...X,iL:V('W_load'),iI:V('W_id'),iT:V('third'),iU:V('third_id')},fr),mk(pg.pi,{iI:V('W_id'),iU:V('third_id')},fr)]);o.v=0;o.y0=y0;o.sh=h}
   const[fw,fh]=SC.sheet;o.fl=this.tex(fw,fh,null,'RGBA8','NEAREST');this.draw(pg.pk,{...X,iL:this.fl0,iI:this.fi,iT:none,iU:none},[o.fl],fw,fh,u=>{px(u);at0(u);g.uniform1i(u.front,0)});o.fW=A();o.fI=this.tex(W,H,null,'RGBA8','NEAREST');o.fg=this.tex(W,H,null,'R8');
   const gw=Math.round(W*q),gh=Math.round(H*q),gp=u=>g.uniform2f(u.px,412/gw,892/gh);o.gr=A(gw,gh);this.draw(pg.pg,{...X,iA:I[k+'_a'],iB:I[k+'_b'],iC:I[k+'_c']},[o.gr],gw,gh,u=>{g.uniform2f(u.px,412/gw,892/gh);g.uniform4fv(u.rg,rg);g.uniform4fv(u.rh,rh);g.uniform4fv(u.rs,rs)});await rest();
   const hair=this.hairs(S.seed);o.pa=A(gw,gh);this.draw(pg.pp,{...X,iH:hair},[o.pa],gw,gh,gp);
   const hq=rnd(S.seed*29+11);for(let i=0;i<4;i++)hq();const tb=1+(hq()-.6)*.055,tg=1+(hq()-.5)*.010;o.tint=[1,tg,tb];
   const cloud=await this.pic('cloud');o.cd=this.tex(412,892,null);this.draw(pg.pm,{a:cloud,b:I[k+'_m']||none},[o.cd],412,892);
   for(const t of[tab,lat,hair,cloud,...Object.values(I)])g.deleteTexture(t);this['t_'+k]=performance.now()-t0;return o}
 copy(a,ax,ay,b,bx,by,w,h){const g=this.gl;this.fc??=g.createFramebuffer();g.bindFramebuffer(g.READ_FRAMEBUFFER,this.fc);g.framebufferTexture2D(g.READ_FRAMEBUFFER,g.COLOR_ATTACHMENT0,g.TEXTURE_2D,a,0);g.activeTexture(g.TEXTURE0);g.bindTexture(g.TEXTURE_2D,b);g.copyTexSubImage2D(g.TEXTURE_2D,0,bx,by,ax,ay,w,h);g.bindFramebuffer(g.READ_FRAMEBUFFER,null)}
 turn(o,v){if(!o.strip||o.v===v)return;o.strip[v].forEach((t,i)=>this.copy(t,0,0,o.src[i],0,o.y0,o.c[0].w,o.sh));o.v=v;o.who=null}
 hairs(seed){const c=document.createElement('canvas');c.width=1236;c.height=2676;const x=c.getContext('2d'),hr=rnd(seed*61+3);x.scale(3,3);x.lineCap='round';for(let i=0;i<30;i++){let X=hr()*412,Y=hr()*892,a=hr()*7;const lo=i<7,l=lo?12+hr()*22:2+hr()*hr()*11;x.globalAlpha=lo?.35+.3*hr():.2+.45*hr();x.lineWidth=lo?.18+.12*hr():.14+.16*hr();x.beginPath();x.moveTo(X,Y);const b=(hr()-.5)*1.4;for(let k=0;k<8;k++){X+=Math.cos(a)*l/8;Y+=Math.sin(a)*l/8;a+=b/3+(hr()-.5)*.3;x.lineTo(X,Y)}x.stroke()}
  const g=this.gl,t=g.createTexture();g.bindTexture(g.TEXTURE_2D,t);g.texImage2D(g.TEXTURE_2D,0,g.RGBA8,g.RGBA,g.UNSIGNED_BYTE,c);g.texParameteri(g.TEXTURE_2D,g.TEXTURE_MIN_FILTER,g.LINEAR);g.texParameteri(g.TEXTURE_2D,g.TEXTURE_WRAP_S,g.CLAMP_TO_EDGE);g.texParameteri(g.TEXTURE_2D,g.TEXTURE_WRAP_T,g.CLAMP_TO_EDGE);return t}
 /* who is there: L.figures [{name, at:[x,y] where the feet stand in dp, flip, alt, beat}] (or x,y dp away from where the approved picture has them), else L.life {name:0..1}, else everybody. alt: the other pose of a small gesture, shown on the steps of beat while the picture plays */
 people(L){const g=this.gl,k=L.set,F=this.SC[k].figures,o=this.set[k],[W,H]=this.SC[k].size,st=this.playing?this.step:-1;
  const C=(L.figures||Object.keys(F).filter(n=>(L.life?.[n]??(L.life&&Object.keys(L.life).length?0:F[n].pose?0:1))>=.5).map(name=>({name}))).map(c=>{const n=c.alt2&&st>=0&&c.beat2.includes(st%c.every)?c.alt2:c.alt&&st>=0&&c.beat&&c.beat.includes(st%c.every)?c.alt:c.name,f=F[n];if(!f)return null;const[w,h]=f.size,t=f.foot,fx=c.flip?w-t[0]:t[0];return c.at?[n,Math.round(c.at[0]*2-fx),Math.round(c.at[1]*2-t[1]),w,h,c.flip?1:0,c.house?1:0]:[n,Math.round(f.at[0]+(c.x||0)*2),Math.round(f.at[1]+(c.y||0)*2),w,h,c.flip?1:0]}).filter(Boolean),key=JSON.stringify(C);if(o.who===key)return;
  const T={a:o.bW,b:o.iW,fl:o.fl,fi:this.fi,fs:this.fs},out=[o.fW,o.fI,o.fg],go=(q,z)=>this.draw(this.pfig,T,out,W,H,u=>{g.uniform4i(u.q,...q);g.uniform4i(u.z,...z)});
  // only where somebody was is the place printed again
  if(o.who==null){g.disable(g.SCISSOR_TEST);go([0,0,0,0],[0,0,0,0]);g.enable(g.SCISSOR_TEST)}else{g.enable(g.SCISSOR_TEST);for(const[,x,y,w,h]of o.were){g.scissor(x,y,w,h);go([0,0,0,0],[0,0,0,0])}}
  for(const[n,x,y,w,h,fl,hs]of C){g.scissor(x,y,w,h);go([x,y,...F[n].sheet],[w,fl,h,hs||0])}g.disable(g.SCISSOR_TEST);o.who=key;o.were=C}
 /* ------------------------------------------------ every frame */
 one(L,curt){this.turn(this.set[L.set],(L.set==='storm'?(L.hills??0)>=.5:(L.bent??0)>=.5)?1:0);this.people(L);const g=this.gl,k=L.set,S=this.SC[k],o=this.set[k],P=this.palData,B=S.blocks,at=(x,y,v)=>P.set(v,(y*PW+x)*4),W=this.canvas.width,H=this.canvas.height,I=L.inks,SCc=this.B.scene.clouds||{},nm=n=>B[n]?.id||0,on=n=>{const l=L.life?.[n.split('.')[0]];return l==null?1:l>=.5?1:0};P.fill(0);
  const ink=(id,v,l=1,y=0)=>v&&at(id,y,[...this.K(v),(v[3]??1)*l]),sp=(id,v,y=2)=>v&&at(id,y,[...this.K(v),v[3]??1]),lampn=/lamp/;for(const n in B)if(!(lampn.test(n)&&n!=='window.lamp'))ink(B[n].id,I[n],B[n].load);
  const c=L.cloud,mi=L.wipes.mist||{},sl=L.life?.smoke??1,smo=sl>.02&&(L.life?.smoke!=null||(I['smoke.key'][3]??1)>.5);sp(63,[...I['smoke.key'].slice(0,3),1]);sp(61,[...I['smoke.veil'].slice(0,3),1]);sp(62,L.rain.ink);if(k==='calm')sp(60,[181,170,143,1]);sp(58,L.sun.ink);sp(59,L.moon.ink);sp(47,L.sun.path.ink);sp(46,L.moon.path.ink);sp(55,L.lamp.ink);sp(56,c.grey);sp(57,c.ink);sp(50,c.bar);sp(49,c.lit);sp(48,mi.ink||[...S.paper,0]);
  const CL=(L.clouds||[]).filter(c=>SCc[c.name]&&(c.s??1)>.01).slice(0,3);CL.forEach((c,i)=>{sp(i*3,c.ink||[104,102,94],3);sp(i*3+1,c.ink2||c.ink||[60,56,48],3);sp(i*3+2,c.lit,3)});if(L.wipes.water?.near)sp(48,[...L.wipes.water.near.ink.slice(0,3),1],3);
  at(0,1,[nm('window.lampx')||nm('window.lamp'),nm('door.lampx'),nm('window.lamp'),nm('lantern.light')]);
  for(const r in SLOT){const w=L.wipes[GROUP[r]];if(w)SLOT[r].forEach((q,i)=>{const v=w[BARE[r]?q:r+'.'+q];if(!v||(!v.s&&!v.b))return;const x=i*3,y=40+ROWS[r];at(x,y,[...this.K(v.ink),v.s||1e-4]);at(x+1,y,[v.b||0,v.y0,v.y1===v.y0?v.y1+.01:v.y1,v.p||1.25]);at(x+2,y,[Math.tan((v.ang||0)*Math.PI/180),v.r0||0,v.r1||0,v.xc??(r==='water'&&q==='band'?120:206)])})}
  if(k==='storm'){const c=(a,b,n)=>P.copyWithin((b[1]*PW+b[0])*4,(a[1]*PW+a[0])*4,(a[1]*PW+a[0]+n)*4);c([6,47],[3,49],3);P.fill(0,(47*PW+6)*4,(47*PW+9)*4)} // the dark lies over blades and slope alike
  g.activeTexture(g.TEXTURE0);g.bindTexture(g.TEXTURE_2D,this.pal);g.texSubImage2D(g.TEXTURE_2D,0,0,0,PW,PH,g.RGBA,g.FLOAT,P);
  const st=this.playing?this.step:0,mv=this.playing?1:0,wind=L.wind.mph,k1=1-Math.exp(-wind/24),rest=k==='calm'?1-Math.exp(-4/24):0,sm=wind>(k==='calm'?9:29)?1:0,bs=[];
  const b2=[];if(c.bars>.01)BARS.forEach(([sd,yc,rc,th,at0,kk],i)=>{let q=cl((c.bars-at0+.1)/.35);q=q*q*(3-2*q);if(q>.01){bs.push([sd,yc,rc*(.45+.55*q),th]);b2.push([q,-c.x*kk*.35,i,0])}});
  const FT=this.fit||[0,1e5,738,1,892];this.draw(this.pf,{c0:o.c[0],c1:o.c[1],c2:o.c[2],bW:o.fW,iW:o.fI,bR:o.bR,iR:o.iR,gr:o.gr,pa:o.pa,cd:o.cd,sm:this.smoke,ca:this.ca,rn:this.rain||this.black,pal:this.pal,tS:this.tS,fg:o.fg},null,W,H,u=>{const f4=(n,...v)=>u[n]&&g.uniform4f(u[n],...v),z=L.sun,m=L.moon,on=cl((L.lamp.a-.35)/.3),lamp=on*on*(3-2*on)*Math.min(1,L.lamp.a*1.15);
   g.uniform2f(u.size,W,H);g.uniform2f(u.px,412/W,FT[4]/H);g.uniform4f(u.fit,FT[0],FT[1],FT[2],FT[3]);g.uniform1f(u.fith,FT[4]);g.uniform3fv(u.paper,S.paper.map((v,i)=>v*L.paper[i]/[227,217,188][i]/255));g.uniform3fv(u.tint,o.tint);g.uniform4fv(u.nk,o.nk);g.uniform1i(u.slope,k==='storm'?1:0);
   f4('sunp',z.x,z.y,z.a>.01?z.r:0,z.a);f4('moonp',m.x,m.y,m.a>.01?m.r:0,m.phase>.97?1:m.phase??1);f4('sky2',L.stars>.02?L.stars:0,c.s>.01?c.s:0,c.shift||0,c.amount??1);f4('glt',z.path.a||0,m.path.a||0,0,m.a);
   // wind: gusts in dp at the top of the reeds, step, how far they lie over at rest, how much gust
   f4('wnd',mv*(k==='calm'?5+34*k1:3.2*cl(wind/38)),st,k==='calm'?(k1-rest)*70:0,.45+.55*k1);f4('smk',sl,k==='storm'?1:0,mv?st>>2&3:0,smo?k==='calm'?sm:2+sm:-1);f4('misc',mv,1.07+.42*cl(L.deep||0),L.rain.amount>.01?1:0,lamp);
   f4('misc2',nm('current.key')||0,cl(L.deep||0),(L.lamp.water||0)*(lamp>.05?1:0),(L.moon.a||0)*(m.path.a||0)*cl((L.rim??1)));f4('curt',...curt);const a=mi.far||{},b=mi.low||{},r=mi.river||{};g.uniform4fv(u.mst,[a.y||0,a.h||1,a.a||0,0,b.y||0,b.h||1,b.a||0,0,r.a||0,r.rise||8,0,0]);if(bs.length&&u.bars)g.uniform4fv(u.bars,bs.flat()),g.uniform4fv(u.bars2,b2.flat());g.uniform1i(u.nb,bs.length);const cs=L.clouds||[],A=this.B.scene.clouds;g.uniform1i(u.nc,CL.length);if(CL.length){g.uniform4fv(u.cw,CL.flatMap(c=>[c.x||0,c.y||0,A[c.name].at,A[c.name].y0]));g.uniform4fv(u.cv,CL.flatMap(c=>[c.s??1,A[c.name].h,A[c.name].top,c.lit?.[3]||0]))}
   const hq=k==='storm'?cl(L.hills??0):1;f4('hill',hq<=0||hq>=1?0:hq<.5?1:-1,hq<.5?mix(-330,440,hq*2):mix(-330,440,hq*2-1),Math.tan((L.rain.angle||0)*Math.PI/180),nm('hills.key'));const nw=L.wipes.water?.near,fo=cl(L.foot??0);f4('foot',k==='storm'&&fo>0?mix(900,690,fo):0,nm('fold.key'),L.footlit??.62,0);f4('nearw',nw?.s||0,nw?.b||0,nw?.h||30,nm('hills.crest'))})}
 drops(L){const g=this.gl,W=this.canvas.width,H=this.canvas.height;if(!(L.rain.amount>.01))return;if(!this.rain||this.rain.w!==W||this.rain.h!==H){if(this.rain)g.deleteTexture(this.rain);this.rain=this.tex(W,H,null);this.fr??=g.createFramebuffer();g.bindFramebuffer(g.FRAMEBUFFER,this.fr);g.framebufferTexture2D(g.FRAMEBUFFER,g.COLOR_ATTACHMENT0,g.TEXTURE_2D,this.rain,0)}
  g.bindFramebuffer(g.FRAMEBUFFER,this.fr);g.viewport(0,0,W,H);g.clearColor(0,0,0,0);g.clear(g.COLOR_BUFFER_BIT);g.useProgram(this.pr);g.uniform4f(this.pr.u.u,Math.tan(L.rain.angle*Math.PI/180),this.playing?this.step+1:0,L.rain.amount,1+.25*Math.max(0,L.rain.amount-.8));g.uniform2f(this.pr.u.v,W/412,0);g.uniform1f(this.pr.u.u2,L.rain.white||0);g.uniform1f(this.pr.u.u3,L.rain.from??-400);g.enable(g.BLEND);g.blendEquation(g.MAX);g.bindVertexArray(this.rv);g.drawArraysInstanced(g.TRIANGLE_STRIP,0,20,this.nr);g.bindVertexArray(this.vao);g.disable(g.BLEND);g.blendEquation(g.FUNC_ADD)}
 print(a,b,t){this.last=[a,b,t];this.tp=performance.now();if(!this.live){if(this.img&&this.o.still){const s=this.o.still(b&&t>.5?b:a);if(s&&this.img.getAttribute('src')!==s)this.img.src=s}return}
  const L=this.cur=this.mix(a,b,t||0),z=L.turn?[L.set,L.turn.to.set]:[L.set],miss=z.filter(k=>!this.set[k]);this.tend(b&&t>.5?b:a);if(miss.length){Promise.all(miss.map(k=>this.need(k))).then(()=>this.again(),e=>console.error('press',e));return}this.drops(L);if(L.turn){const x=L.turn.t,r=Math.tan((L.rain.angle||38)*Math.PI/180);this.one(L,[-1,x,r,0]);this.one(L.turn.to,[1,x,r,0])}else this.one(L,[0,0,0,0])}
 play(on){this.playing=on;clearInterval(this.iv);if(on&&this.live)this.iv=setInterval(()=>{if(document.hidden)return;this.step++;if(performance.now()-(this.tp||0)>90)this.again()},1000/this.fps);this.again()}
 again(){if(this.last)this.print(...this.last)}
 ms(n=20){const g=this.gl,p=new Uint8Array(4),f=()=>{this.again();g.bindFramebuffer(g.FRAMEBUFFER,null);g.readPixels(0,0,1,1,g.RGBA,g.UNSIGNED_BYTE,p)};f();const t=performance.now();for(let i=0;i<n;i++)f();return(performance.now()-t)/n}
}
Object.assign(LivePress,{ROWS,SLOT,GROUP,mixInk,toLab,toRgb});window.LivePress=LivePress;
})();
