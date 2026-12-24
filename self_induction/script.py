import ast
import pathlib

titles = (
    '断电的一瞬间，谁的电流反向了？'
    '|电压藏在斜率里'
    '|让斜率画出电流'
    '|离终点还差多少？'
    '|0.5 s 之后'
    '|电源离场，电流改道'
    '|为什么快了 4 倍？'
    '|反向就一定更亮吗？'
    '|磁场里的 4.5 J'
    '|换一张电路图怎么办？'
).split('|')

source = pathlib.Path('narration.txt').read_text(encoding='utf-8')
rows = ast.literal_eval(source[source.index('['):source.rindex(']') + 1])

SCENES = []
for i, t in enumerate(titles, 1):
    scene_lines = []
    for row in rows:
        if int(row[0]) == i:
            if len(row) >= 3:
                scene_lines.append((row[1], row[2]))
            else:
                scene_lines.append((row[1],))
    SCENES.append(dict(kind=str(i), title=t, tag='%02d' % i, lines=scene_lines))

assert all(s['lines'] for s in SCENES)
