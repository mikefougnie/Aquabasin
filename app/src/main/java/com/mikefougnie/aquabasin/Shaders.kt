package com.mikefougnie.aquabasin

import android.opengl.GLES20

class Program(vertex: String, fragment: String) {
    val id: Int = GLES20.glCreateProgram()
    private val uniforms = HashMap<String, Int>()

    init {
        GLES20.glAttachShader(id, compile(GLES20.GL_VERTEX_SHADER, vertex))
        GLES20.glAttachShader(id, compile(GLES20.GL_FRAGMENT_SHADER, fragment))
        GLES20.glBindAttribLocation(id, 0, "aPos")
        GLES20.glBindAttribLocation(id, 1, "aNrm")
        GLES20.glBindAttribLocation(id, 2, "aExtra")
        GLES20.glLinkProgram(id)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(id, GLES20.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "Shader link failed: " + GLES20.glGetProgramInfoLog(id) }
    }

    private fun compile(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { "Shader compile failed: " + GLES20.glGetShaderInfoLog(shader) }
        return shader
    }

    fun loc(name: String) = uniforms.getOrPut(name) { GLES20.glGetUniformLocation(id, name) }
}

private const val PRECISION = """
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
"""

private const val NOISE = """
float hs(vec3 p){return fract(sin(dot(p,vec3(127.1,311.7,74.7)))*43758.5453);}
float ns(vec3 p){vec3 i=floor(p),f=fract(p);f=f*f*(3.-2.*f);
return mix(mix(mix(hs(i),hs(i+vec3(1,0,0)),f.x),mix(hs(i+vec3(0,1,0)),hs(i+vec3(1,1,0)),f.x),f.y),
mix(mix(hs(i+vec3(0,0,1)),hs(i+vec3(1,0,1)),f.x),mix(hs(i+vec3(0,1,1)),hs(i+vec3(1,1,1)),f.x),f.y),f.z);}
"""

const val SOLID_VS = """
attribute vec3 aPos,aNrm,aExtra;
uniform mat4 uViewProj,uModel;
varying vec3 vN,vTint,vP;
void main(){vec4 w=uModel*vec4(aPos,1.);vP=w.xyz;vN=(uModel*vec4(aNrm,0.)).xyz;vTint=aExtra;gl_Position=uViewProj*w;}
"""

const val SOLID_FS = PRECISION + """
uniform vec4 uColor;
uniform float uGlow,uUnlit;
uniform vec3 uEye;
varying vec3 vN,vTint,vP;
void main(){
vec3 base=uColor.rgb*vTint;
vec3 n=normalize(vN),v=normalize(uEye-vP),l=normalize(vec3(-7.,14.,6.));
if(dot(n,v)<0.)n=-n;
vec3 hemi=mix(vec3(.227,.165,.251),vec3(.737,.831,1.),n.y*.5+.5)*.8;
vec3 sun=vec3(1.,.894,.769)*max(dot(n,l),0.)*.9;
float spec=pow(max(dot(reflect(-l,n),v),0.),24.)*.18;
vec3 lit=base*(hemi+sun)+spec+base*uGlow;
gl_FragColor=vec4(mix(lit,base,uUnlit),uColor.a);}
"""

const val SKY_VS = """
attribute vec3 aPos;
varying float vY;
void main(){vY=aPos.y*.5+.5;gl_Position=vec4(aPos.xy,.999,1.);}
"""

const val SKY_FS = PRECISION + """
varying float vY;
void main(){
float y=1.-vY;
vec3 a=vec3(.043,.078,.22),b=vec3(.227,.31,.604),c=vec3(.878,.541,.525),d=vec3(.137,.157,.353);
vec3 col=y<.55?mix(a,b,y/.55):y<.8?mix(b,c,(y-.55)/.25):mix(c,d,(y-.8)/.2);
gl_FragColor=vec4(col,1.);}
"""

const val WATER_VS = """
attribute vec3 aPos,aNrm,aExtra;
uniform mat4 uViewProj,uModel;
uniform float t;
varying vec3 p,vn,vi;
void main(){vi=aExtra;vn=(uModel*vec4(aNrm,0.)).xyz;vec4 wp=uModel*vec4(aPos,1.);
float calm=(1.-aExtra.x)*aExtra.z*smoothstep(0.,.4,aExtra.y);
wp.y+=calm*(.035*sin(wp.x*2.3+wp.z*1.1+t*2.1)+.025*sin(wp.z*3.1-wp.x*1.7+t*2.7));
p=wp.xyz;gl_Position=uViewProj*wp;}
"""

const val WATER_FS = PRECISION + NOISE + """
uniform float t;
uniform vec3 uEye;
varying vec3 p,vn,vi;
float wv(vec2 q){return ns(vec3(q*1.7+vec2(t*.35,t*.2),t*.3))+.5*ns(vec3(q.yx*3.6-vec2(t*.5,-t*.3),t*.5));}
void main(){float f=vi.x,d=vi.y;vec3 n=normalize(vn);
vec2 q=p.xz;float e=.08,h0=wv(q);vec2 g=vec2(wv(q+vec2(e,0))-h0,wv(q+vec2(0,e))-h0)/e;
n=normalize(n+vec3(-g.x,0,-g.y)*.22*(1.-f)*step(.5,vi.z));
vec3 v=normalize(uEye-p),l=normalize(vec3(-.5,.9,.3)),r=reflect(-v,n);
float fr=pow(1.-max(dot(n,v),0.),3.);
float sp=pow(max(dot(reflect(-l,n),v),0.),90.)*1.2+pow(max(dot(reflect(-l,n),v),0.),12.)*.18;
vec3 col=mix(vec3(.07,.66,.82),vec3(.01,.27,.58),smoothstep(.05,.9,d));
vec3 sky=mix(vec3(.85,.62,.72),vec3(.35,.5,.9),clamp(r.y,0.,1.));
col=mix(col,sky,.12+fr*.6);col+=sp;
col+=vec3(.55,.8,.85)*(1.-smoothstep(.015,.06,d))*step(.5,vi.z)*(.25+.15*ns(vec3(q*4.,t*1.5)));
col=mix(col,vec3(.82,.95,1.)+sp,f*.8);
float thin=mix(.45,1.,max(f,smoothstep(.02,.12,d)));
gl_FragColor=vec4(col,mix(mix(.86,.95,smoothstep(0.,.6,d)),.96,f)*thin);}
"""

const val DROP_VS = """
attribute vec3 aPos,aNrm;
uniform mat4 uViewProj,uModel;
uniform float t;
varying vec3 p,n,o;
void main(){o=aPos;vec3 q=aPos;
float wob=sin(q.y*11.+t*9.)*.09+sin(atan(q.z,q.x+.0001)*3.+t*7.)*.06;q.xz*=1.+wob;q.y*=1.+.08*sin(t*8.);
vec4 wp=uModel*vec4(q,1.);p=wp.xyz;n=(uModel*vec4(aNrm,0.)).xyz;gl_Position=uViewProj*wp;}
"""

const val DROP_FS = PRECISION + NOISE + """
uniform float t;
uniform vec3 uEye;
varying vec3 p,n,o;
void main(){vec3 N=normalize(n),v=normalize(uEye-p),l=normalize(vec3(-.5,.8,.6));
float fr=pow(1.-max(dot(N,v),0.),2.);float sp=pow(max(dot(reflect(-l,N),v),0.),40.);
float sh=pow(ns(o*9.+vec3(0,t*2.5,t)),5.)*2.2;
vec3 col=mix(vec3(.02,.45,.85),vec3(.75,.98,1.),fr)+sp*1.3+sh;gl_FragColor=vec4(col,.72+fr*.25+sp);}
"""

const val MAGMA_VS = """
attribute vec3 aPos;
uniform mat4 uViewProj,uModel;
varying vec3 o;
void main(){o=aPos;gl_Position=uViewProj*uModel*vec4(aPos,1.);}
"""

const val MAGMA_FS = PRECISION + NOISE + """
uniform float t;
varying vec3 o;
void main(){float a=ns(o*7.+vec3(0,-t*.8,t*.3))+.5*ns(o*15.+t);float crack=1.-smoothstep(0.,.22,abs(a-.75));
vec3 col=mix(vec3(.13,.03,.02),vec3(.55,.06,0),smoothstep(.55,1.1,a));col=mix(col,vec3(1.,.55,.02),crack);
col+=vec3(1.,.85,.3)*pow(crack,4.);gl_FragColor=vec4(col,1.);}
"""

const val FLAME_VS = NOISE + """
attribute vec3 aPos;
uniform mat4 uViewProj,uModel;
uniform vec3 uEye;
uniform float t;
varying vec3 o;
varying float k,rim;
void main(){o=aPos;vec3 d=normalize(aPos),q=aPos;float a=ns(d*3.5+vec3(0,-t*4.,0));float up=max(0.,d.y);
q+=d*a*.16;q.y+=up*up*(.25+.9*ns(d*5.+vec3(t*2.,-t*6.,0)));k=up;
vec4 wp=uModel*vec4(q,1.);rim=1.-abs(dot(normalize((uModel*vec4(d,0.)).xyz),normalize(uEye-wp.xyz)));
gl_Position=uViewProj*wp;}
"""

const val FLAME_FS = PRECISION + NOISE + """
uniform float t;
varying vec3 o;
varying float k,rim;
void main(){float a=ns(o*9.+vec3(0,-t*7.,0));vec3 col=mix(vec3(1.,.8,.15),vec3(1.,.15,0),clamp(k+rim*.5,0.,1.));
float al=clamp(smoothstep(.2,.75,a)*(.35+rim*1.1)*(1.-k*.3),0.,.95);gl_FragColor=vec4(col,al);}
"""
