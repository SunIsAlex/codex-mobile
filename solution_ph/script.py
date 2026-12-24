import ast
import pathlib

titles = pathlib.Path("titles.txt").read_text(encoding="utf-8").splitlines()
source = pathlib.Path("narration.txt").read_text(encoding="utf-8")
rows = ast.literal_eval(source[source.index("["):source.rindex("]") + 1])

SCENES = []
for i, t in enumerate(titles, 1):
    scene_lines = [(r[1], r[2]) for r in rows if int(r[0]) == i]
    SCENES.append(dict(kind=str(i), title=t, tag="%02d" % i, lines=scene_lines))

assert len(SCENES) == 10 and all(s["lines"] for s in SCENES)
