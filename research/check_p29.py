from pathlib import Path
from hashlib import sha256
import re

root = Path(__file__).resolve().parents[1]
def read(name):
    return (root/name).read_text(encoding='utf8')

history = read("docs/p29-history.md")
rq = read("docs/p29.md")
expected = list("123456")
for content in (rq, read("docs/roadmap-p0-p50.md")):
    assert re.findall(r"^\|\s*RQ(\d)", content, re.M)==expected
for i in expected:
    row, = [r for r in rq.splitlines() if r.startswith("|RQ"+i+" P29-H"+i)]
    cells = row.strip("|").split("|")
    assert len(cells)==6 and all(c.strip() for c in cells)
for name in ["docs/research.md","experiments/p22-registration.md"]:
    assert sha256((root/name).read_bytes()).hexdigest().upper() in history
for key, value in [("P0-H3","库契约"),("P22-H3","80%")]:
    row, = [r for r in history.splitlines() if r.startswith("|"+key)]
    assert value in row
assert "正例 0 个" in history and "证据不足" in history
assert 7/10 < .8 < 7/8 and "7/8 只作探索" in history
for name in ("docs/p29.md","docs/p29-history.md"):
    digest = sha256((root/name).read_bytes()).hexdigest()
    print(name,digest)
    if (root/"experiments/p29.md").exists():
        assert digest in read("experiments/p29.md"), name
