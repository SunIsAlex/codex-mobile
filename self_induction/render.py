import os,sys,re,json,subprocess,functools,wave
from math import *
from PIL import Image,ImageDraw,ImageFont,ImageColor
import tex_engine as tex
os.environ.setdefault("NODE_PATH",os.path.expanduser("~/video/equivalent_source/tex_tools/node_modules"))
B,Y,R,G,W,M='#58C4DD','#FFDC59','#FF6B73','#82D897','#F1F5FA','#96A6BA'
forms=r'''E=6\,\mathrm V,\quad R=6\,\Omega|r=2\,\Omega,\quad L=1\,\mathrm H|i_R(0^+)=\,?
u_L=L\frac{di}{dt}|\mathcal E=-L\frac{di}{dt}|u_{AB}=ri+u_L
E=ri+L\,i'|i'=6-2i|I_\infty=E/r=3\,\mathrm A
x=3-i,\quad x'=-i'|x'=-2x|(Ce^{kt})'=kCe^{kt}|x(0)=3,\quad x=3e^{-2t}|i=3(1-e^{-2t})
i=3(1-e^{-2t})|u_L=6e^{-2t}|u_{AB}=2i+u_L=6|\tau=L/r=0.50\,\mathrm s
i(0^+)=3\,\mathrm A|i_R=-i=-3\,\mathrm A|u_{AB}=Ri_R=-18\,\mathrm V|u_L=u_{AB}-ri=-24\,\mathrm V
Li'=-(R+r)i|i=3e^{-8t}|u_L=-24e^{-8t}|\tau=\frac{L}{R+r}=0.125\,\mathrm s
P=Ri_R^2|P=54e^{-16t}\,\mathrm W|P>6\,\mathrm W\iff t<0.137\,\mathrm s|3(1-e^{-2T})>1|T>\frac12\ln(3/2)\approx0.203\,\mathrm s
P_L=Li\,i'|\frac{d}{dt}(i^2)=2i\,i'|W=\frac12Li^2=4.5e^{-16t}\,\mathrm J|Q_R:Q_r=6:2=3:1
i(0^+)=i(0^-)|\tau=L/R_{\rm eq}|i(t)=I_\infty+(I_0-I_\infty)e^{-t/\tau}'''.splitlines()
forms=[f.split('|') for f in forms]
colors=[[W,B,Y],[R,Y,W],[W,B,G],[Y,Y,W,G,B],[B,R,W,Y],[B,Y,W,R],[W,B,R,Y],[Y,Y,W,B,G],[W,B,G,Y],[B,Y,W]]
for fs,cs in zip(forms,colors):
 for f,c in zip(fs,cs):tex.register_tex(f,46,ImageColor.getrgb(c),scale=1)
tex.flush_tex()
@functools.lru_cache(None)
def font(size):
 return ImageFont.truetype('/system/fonts/NotoSansCJK-Regular.ttc',size,index=2)
@functools.lru_cache(2400)
def label(s,n,c):
 f=font(n)
 a=Image.new('RGBA',(ceil(f.getlength(s))+16,n*2))
 ImageDraw.Draw(a).text((8,n),s,font=f,fill=c,anchor='lm')
 return a
def txt(x,y,s,n=36,c=W):
 a=label(str(s),n,c); im.paste(a,(int(x-a.width/2),int(y-a.height/2)),a)

_MATH_SPLIT = re.compile(r'(\$[^$]+\$)')

def split_math(s):
 parts = []
 for tok in _MATH_SPLIT.split(str(s)):
  if not tok:
   continue
  if tok.startswith('$') and tok.endswith('$') and len(tok) > 2:
   parts.append(('math', tok[1:-1]))
  else:
   parts.append(('text', tok))
 return parts

def precompile_subtitles(texts, size=44, c=W):
 rgb = ImageColor.getrgb(c)
 for s in texts:
  for kind, val in split_math(s):
   if kind == 'math':
    tex.register_tex(val, size=size * 1.02, color=rgb, display=False, scale=1)
 tex.flush_tex()

@functools.lru_cache(512)
def subtitle_img(s, n=44, c=W, max_w=1780):
 parts = split_math(s)
 rgb = ImageColor.getrgb(c)
 f = font(n)
 ascent, descent = f.getmetrics()
 pad_math = max(4, round(n * 0.12))
 items = []
 total_w = 0.0
 max_above = float(ascent)
 max_below = float(descent)
 for kind, val in parts:
  if kind == 'text':
   w = f.getlength(val)
   items.append(('text', val, w, 0.0))
   total_w += w
  else:
   pic, base = tex.tex_img_with_baseline(val, size=n * 1.02, color=rgb, display=False, scale=1)
   items.append(('math', pic, pic.width + 2 * pad_math, base))
   total_w += pic.width + 2 * pad_math
   max_above = max(max_above, base)
   max_below = max(max_below, pic.height - base)
 w_px = max(2, ceil(total_w) + 20)
 h_px = max(2, ceil(max_above + max_below) + 12)
 baseline_y = ceil(max_above) + 6
 canvas = Image.new('RGBA', (w_px, h_px), (0, 0, 0, 0))
 dr = ImageDraw.Draw(canvas)
 cur_x = 10.0
 for kind, val, seg_w, base in items:
  if kind == 'text':
   dr.text((cur_x, baseline_y), val, font=f, fill=c, anchor='ls')
  else:
   y_top = int(round(baseline_y - base))
   canvas.alpha_composite(val, (int(round(cur_x + pad_math)), y_top))
  cur_x += seg_w
 if canvas.width > max_w:
  scale = max_w / canvas.width
  canvas = canvas.resize((max_w, max(2, round(canvas.height * scale))), Image.Resampling.LANCZOS)
 return canvas

def draw_subtitle(x, y, s, n=44, c=W):
 img = subtitle_img(str(s), n, c)
 im.paste(img, (int(x - img.width / 2), int(y - img.height / 2)), img)

def srt_text(s):
 def conv_math(m):
  t = m.group(1)
  t = t.replace(r'\frac{1}{2}', '(1/2)')
  t = t.replace(r'\frac{di}{dt}', 'di/dt')
  t = t.replace(r'\mathcal{E}', 'E')
  t = t.replace(r'\Delta', 'Δ')
  t = t.replace(r'\Omega', 'Ω')
  t = t.replace(r'\tau', 'τ')
  t = t.replace(r'\infty', '∞')
  t = t.replace(r'{\rm eq}', 'eq')
  t = re.sub(r'\\mathrm\{([^}]+)\}', r'\1', t)
  t = t.replace(r'\,', ' ')
  t = t.replace('^{kt}', '^(kt)')
  t = t.replace('^{-2t}', '^(-2t)')
  t = t.replace('^{-8t}', '^(-8t)')
  t = t.replace('^{-16t}', '^(-16t)')
  t = t.replace('^{-t/τ}', '^(-t/τ)')
  t = t.replace('^2', '²')
  t = t.replace('^+', '⁺')
  t = re.sub(r'_\{([^}]+)\}', r'_\1', t)
  t = re.sub(r'\s+', ' ', t).strip()
  return t
 out = re.sub(r'\$([^$]+)\$', conv_math, str(s))
 assert '$' not in out and '\\' not in out, f"Unconverted LaTeX in SRT: {out}"
 return out
def line(pts,c=W,w=4):d.line(pts,fill=c,width=w,joint='curve')
def dot(x,y,c,r=8):d.ellipse((x-r,y-r,x+r,y+r),fill=c)
def state(off,t,I=3):
 i=I*exp(-8*t) if off else 3*(1-exp(-2*t))
 j=-i if off else 1
 return i,j,6*j-2*i,6*j
def circuit(off,t,clock,I=3):
 i,j,u,v=state(off,t,I)
 x,y,z=176,497,847
 line([(x,453),(x,245),(270,245)])
 line([(270,245),(390,165 if off else 245)],Y)
 line([(390,245),(z,245),(z,326)])
 line([(z,426),(z,506)])
 line([(z,666),(z,752),(x,752),(x,483)])
 line([(x-45,453),(x+45,453)],W,7);line([(x-22,483),(x+22,483)],W,7)
 txt(94,468,'6 V',34);txt(330,191 if not off else 280,'S',30,Y)
 for a in (270,390):dot(a,245,Y)
 line([(y,245),(y,428)]);line([(y,544),(y,752)])
 for a,b in [(y,245),(y,752)]:dot(a,b,W)
 txt(y,199,'A',34);txt(y,795,'B',34)
 d.rectangle((821,326,873,426),outline=W,width=4)
 txt(936,375,'2 Ω',31)
 for k in range(4):
  yy=506+k*40
  line([(z+48*sin(q*pi/40),yy+20-20*cos(q*pi/40)) for q in range(41)],B,5)
 txt(958,586,'1 H',31,B)
 for a in range(96,56,-2):
  b=int(55*(1-a/98)*abs(j))
  dot(y,486,(b,int(b*.8),0),a)
 line([(y,386),(y,428)]);line([(y,544),(y,586)])
 d.ellipse((y-58,428,y+58,544),outline=Y,width=5)
 for a in (-1,1):line([(y-40,486-40*a),(y+40,486+40*a)],Y,5)
 txt(375,486,'6 Ω',32,Y)
 for xx,amp,col,lo,hi in [(y,j,Y,245,428),(y,j,Y,544,752),(z,i,B,245,326),(z,i,B,426,506),(z,i,B,666,752)]:
  if abs(amp)<.005:continue
  flow=I*(1-exp(-8*t))/8 if off else t-0.5*(1-exp(-2*t))
  if xx==y:flow=-flow if off else t
  flow=clock*amp*.28
  for a in range(3):dot(xx,lo+(hi-lo)*((a/3+flow*.68)%1),col,6)
 for xx,amp,col in [(y-55,j,Y),(z-55,i,B)]:
  h=1 if amp>=0 else -1
  if abs(amp)>.005:
   line([(xx,660-38*h),(xx,660+38*h)],col)
   line([(xx-10,660+23*h),(xx,660+38*h),(xx+10,660+23*h)],col)
  txt(xx-95,655,f'{amp:.2f} A',32,col)
 txt(319,852,f'线圈  {v:.2f} V',33,W);txt(790,852,f'电感  {0 if abs(u)<.005 else u:.2f} V',33,R)
def graph(k,p,q):
 off=k in (7,8,9)
 T=.72 if off else 2.5
 t=T*p
 i,j,u,v=state(off,t)
 X=lambda a:150+a*855/T
 H=54 if k==8 else 4.5 if k==9 else 6 if k==5 else 3
 Yp=lambda a:730-470*a/H
 for h in range(7):
  yy=Yp(H*h/6)
  line([(150,yy),(1010,yy)],'#182332',2)
  if h%2==0:txt(95,yy,'%g'%(H*h/6),27,M)
 for h in range(6):
  xx=X(T*h/5);line([(xx,230),(xx,730)],'#182332',2)
  txt(xx,769,'%.2f'%(T*h/5),25,M)
 line([(150,215),(150,730),(1030,730)],M,3);txt(1000,812,'t / s',29,M)
 if k==3:
  for ix in range(15):
   for iy in range(12):
    a,b=X(ix*T/15),Yp(iy*.28)
    angle=atan((6-2*iy*.28)*470*T/(H*855))
    dx,dy=19*cos(angle),19*sin(angle)
    line([(a-dx,b+dy),(a+dx,b-dy)],'#35526C',3)
 def curve(fn,c):
  pts=[(X(t*q/250),Yp(fn(t*q/250))) for q in range(251)]
  line(pts,c,6);dot(*pts[-1],c,10)
 line([(X(t),225),(X(t),730)],'#566173',2)
 if k==8:
  curve(lambda a:54*exp(-16*a),Y)
  line([(150,Yp(6)),(1005,Yp(6))],R,3)
  txt(565,178,f'P = {6*j*j:.2f} W      •      6 W',36,Y)
 elif k==9:
  curve(lambda a:4.5*exp(-16*a),G)
  curve(lambda a:4.5*(1-exp(-16*a)),Y)
  txt(342,178,f'磁能  {i*i/2:.2f} J',34,G);txt(806,178,f'热量  {4.5-i*i/2:.2f} J',34,Y)
 else:
  curve(lambda a:state(off,a)[0],B)
  txt(321,177,f'i = {i:.2f} A',35,B)
  if k==5:
   curve(lambda a:6*exp(-2*a),R);txt(765,177,f'电感  {0 if abs(u)<.005 else u:.2f} V',34,R)
   curve(lambda a:6*(1-exp(-2*a)),Y)
  elif k==4:
   curve(lambda a:3*exp(-2*a),Y)
   line([(X(t),Yp(3)),(X(t),Yp(i))],Y,5)
   txt(777,177,f'x = {3-i:.2f} A',35,Y)
  else:
   txt(752,177,f'斜率  {u:.2f} A/s',34,R)
   if k==2 and q<.31:
    h=.65*max(0,1-q/.31)+.001
    b=state(False,t+h)[0]
    line([(X(t),Yp(i)),(X(t+h),Yp(b))],Y,5)
    dot(X(t+h),Yp(b),Y,10)
   a=min(.13*T,0.64/max(abs(u),.01))
   line([(X(t-a),Yp(i-u*a)),(X(t+a),Yp(i+u*a))],R,4)
 txt(570,855,{2:'切线斜率 × 电感量 = 电感电压',3:'斜率场    ·    每一笔都由方程决定',4:'黄色曲线记录剩余差距',5:'蓝   电流 / A      红   电感电压 / V      黄   内阻电压 / V',7:'断电后重新计时    ·    电流 / A',8:'金色   灯功率 / W       红线   原功率',9:'磁能 + 热量 = 4.50 J'}[k],29,M)
def frame(s,now):
 global im,d
 im=Image.new("RGB",(1920,1080),'#030508');d=ImageDraw.Draw(im)
 k=int(s['kind']);fs=forms[k-1]
 q=(now-s['start'])/(s['end']-s['start'])
 starts=[[2,3,4],[2,3,5],[2,4,6],[1,3,5,7,8],[0,0,2,4],[1,3,4,5],[0,2,4,5],[0,1,2,6,7],[1,2,4,6],[2,4,5]][k-1]
 def cue(j):
  return s['cues'][min(j,len(s['cues'])-1)]['start']
 p=min(1,(q*2)%1*1.1)
 if k==2 and q<.5:p=.16+.15*q
 if k==8:p=min(1,q*2.1)
 if k==4:p=q
 if k==5 and cue(4)<=now<cue(6):p=.2
 if k==7 and cue(5)<=now<cue(6):p=.125/.72
 txt(102,73,'%02d'%k,39,B)
 txt(960,71,s['title'],52)
 line([(65,124),(1855,124)],'#20303E',2)
 if k==10 and now<cue(2):
  txt(555,405,'如果没有灯泡提供回路呢？',52,Y)
  txt(555,555,'寄生电容    ·    绝缘击穿    ·    电弧',37,M)
 elif k in (1,6,10):
  off=(k==6 and now>=cue(0)+4) or (k==10 and q>.5)
  circuit(off,0 if off else 10,now)
  if k==6 and off:txt(555,159,'断开后瞬间',30,Y)
 elif k==8 and now>=cue(4):
  circuit(True,0,now,3*(1-exp(-.2)))
  txt(550,158,'仅通电 0.10 s     ·     断开后 1.77 W',32,Y)
 else:graph(k,p,q)
 for j,f in enumerate(fs):
  start=(cue(starts[j])-s["start"])/(s["end"]-s["start"])
  alpha=min(1,max(0,(q-start)*35))
  if alpha==0 or (k==8 and now>=cue(4) and j in (1,2)):continue
  pic=tex.tex_img(f,46,ImageColor.getrgb(colors[k-1][j]),scale=1)
  if pic.width>748:pic=pic.resize((748,round(pic.height*748/pic.width)),Image.Resampling.LANCZOS)
  if alpha<1:
   pic=pic.copy();pic.putalpha(pic.getchannel("A").point(lambda v:int(v*alpha)))
  im.paste(pic,(int(1465-pic.width/2),int(500+(j-(len(fs)-1)/2)*136-pic.height/2+20*(1-alpha))),pic)
 for cue in s['cues']:
  if cue['start']<=now<cue['end']:
   draw_subtitle(960,970,cue['text'],44,W)
 line([(70,1045),(1850,1045)],'#23313E',4)
 line([(70,1045),(70+1780*q,1045)],B,4)
 return im
def stamp(t):
 m=round(t*1000)
 return '%02d:%02d:%02d,%03d'%(m//3600000,m//60000%60,m//1000%60,m%1000)
def audio(scenes):
 with wave.open('build/voice.wav','wb') as w,open('自感.srt','w',encoding='utf-8') as sub:
  w.setparams((1,2,24000,0,'NONE','NONE'))
  n=0
  for s in scenes:
   for a in s['cues']:
    n+=1
    print(n,stamp(a['start'])+' --> '+stamp(a['end']),srt_text(a['text']),'',sep='\n',file=sub)
    w.writeframes(b'\0\0'*max(0,round(24000*a['start'])-w.tell()))
    w.writeframes(subprocess.check_output(['ffmpeg','-loglevel','error','-i',a['file'],'-ar','24000','-ac','1','-f','s16le','-']))
  w.writeframes(b'\0\0'*max(0,round(24000*scenes[-1]['end'])-w.tell()))
if __name__=='__main__':
 scenes=json.load(open('build/timeline.json',encoding='utf-8'))
 precompile_subtitles([c['text'] for s in scenes for c in s['cues']])
 if 'subcheck' in sys.argv:
  cues=[c['text'] for s in scenes for c in s['cues'] if '$' in c['text'] or any(ch.isdigit() for ch in c['text'])]
  cols=2
  rows=(len(cues)+cols-1)//cols
  cell_w,cell_h=960,90
  sheet=Image.new('RGB',(cell_w*cols,cell_h*rows),'#030508')
  dr=ImageDraw.Draw(sheet)
  for idx,text in enumerate(cues):
   img=subtitle_img(text,44,W,max_w=1780)
   scaled=img.resize((round(img.width*0.5),round(img.height*0.5)),Image.Resampling.LANCZOS)
   cx=(idx%cols)*cell_w+cell_w//2
   cy=(idx//cols)*cell_h+cell_h//2
   sheet.paste(scaled,(cx-scaled.width//2,cy-scaled.height//2),scaled)
   dr.line([((idx%cols)*cell_w,(idx//cols+1)*cell_h-1),((idx%cols+1)*cell_w,(idx//cols+1)*cell_h-1)],fill='#182332',width=1)
  sheet.save('build/subcheck.png')
  print(f'Saved build/subcheck.png ({len(cues)} cues)')
 elif 'preview' in sys.argv:
  grid=Image.new('RGB',(1280,360*5))
  for idx,s in enumerate(scenes):
   z=frame(s,s['start']+.83*(s['end']-s['start']))
   grid.paste(z.resize((640,360)),(idx%2*640,idx//2*360))
   if not idx:
    cov=frame(s,s['end']-.2)
    cov.save('封面.png')
    cov.save('cover.jpg',quality=95)
  grid.save('build/check.jpg',quality=93)
 else:
  audio(scenes)
  enc=subprocess.Popen('ffmpeg -y -loglevel error -f rawvideo -pixel_format rgb24 -video_size 1920x1080 -framerate 24 -i - -i build/voice.wav -c:v libx264 -preset ultrafast -crf 17 -pix_fmt yuv420p -c:a aac -b:a 128k -movflags +faststart 自感.mp4'.split(),stdin=subprocess.PIPE)
  for s in scenes:
   print(s['title'],flush=True)
   for n in range(round(s['start']*24),round(s['end']*24)):
    enc.stdin.write(frame(s,n/24).tobytes())
  enc.stdin.close()
  assert enc.wait()==0
