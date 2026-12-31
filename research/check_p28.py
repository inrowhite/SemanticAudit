"""Offline structural check. Source interpretation still needs independent review."""
import re
from pathlib import Path

docs = Path(__file__).resolve().parents[1] / "docs"
for name, expected in [("p28-core","FPCA"),("p28-extended","LXSM"),("p28","G")]:
    body = (docs / (name+".md")).read_text(encoding="utf8")
    rows = [r for r in body.splitlines() if r.startswith("|") and "https://" in r]
    assert len(rows)==len(expected), name
    for code in expected:
        row, = [r for r in rows if re.match(r"\|\s*"+code,r)]
        fields = row.strip("|").split("|")
        assert len(fields)>=5 and all(f.strip() for f in fields), row
        assert re.search(r"20\d\d",row) and re.search(r"\]\(https://[^)]+\)", row)
    for link in re.findall(r"\]\(([^:)]+\.md)\)",body):
        assert (docs/link).is_file(), link
    print(name, expected)
