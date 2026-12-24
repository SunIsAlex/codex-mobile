import json,subprocess,math,wave
from render import state
for off,I in [(False,3),(True,3),(True,3*(1-math.exp(-.2)))]:
 for k in range(1001):
  t=k/500;h=1e-7
  i,j,u,v=state(off,t,I)
  z=state(off,t+h,I)[0]
  assert abs((z-i)/h-u)<1e-4
  assert abs((z*z-i*i)/(2*h)+6*j*j+2*i*i-(0 if off else 6*(1+i)))<1e-4
print('3003 RL and energy tests passed')
timeline=json.load(open('build/timeline.json'))
probe=json.loads(subprocess.check_output('ffprobe -v error -show_streams -of json 自感.mp4'.split()))
v,a=probe['streams'][:2]
assert (v['width'],v['height'],v['r_frame_rate'])==(1920,1080,'24/1')
assert abs(float(a['duration'])-float(v['duration']))<.1
assert abs(float(a['duration'])-timeline[-1]['end'])<.1
cues=[c for s in timeline for c in s['cues']]
assert all(c['end']<n['start'] for c,n in zip(cues,cues[1:]))
assert open('自感.srt').read().count('-->')==len(cues)
print(len(cues),v['nb_frames'],v['duration'],a['duration'])
subprocess.run('ffmpeg -v error -xerror -i 自感.mp4 -f null -'.split(),check=True)
