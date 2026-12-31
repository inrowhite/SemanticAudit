"""P35 independent reconstruction. Default mode never reads labels or predictions."""
from hashlib import sha256
from itertools import combinations
from pathlib import Path
import json
import re
import sys

HERE = Path(__file__).resolve().parent
DATA = HERE.parents[1] / "fixtures/role-study"
FRESH = ("FreshA", "FreshB")
BASE = ("TrainA", "TrainB", "DevA", "DevB", "EvalA", "EvalB")


def read(path):
    return json.loads(path.read_bytes())


def digest(path):
    return sha256(path.read_bytes()).hexdigest()


def templates(path):
    """Compare normalized caller bodies and their prefix-free call patterns."""
    bodies = re.findall(r"void s\d+\([^)]*\)\s*\{([^{}]+)\}", path.read_text(encoding="utf-8"))
    keep = {"if", "else", "int", "boolean", "this"}
    def normalize(body):
        names = {}
        def symbol(m):
            word = m.group()
            return word if word in keep else names.setdefault(word, f"v{len(names)}")
        return re.sub(r"\s+", "", re.sub(r"\b[A-Za-z_]\w*", symbol, body))
    return ({normalize(b) for b in bodies},
            {normalize(re.sub(r"^\s*(?:int|boolean)\s+[^;]+;", "", b)) for b in bodies})


def rebuild():
    from extract import extract
    facts = extract("fresh", (FRESH,))
    fixed = HERE / "fresh-facts.json"
    if facts != read(fixed):
        raise ValueError("fresh facts mismatch")
    historical = read(HERE / "base-facts.json")
    if set(historical) != set(BASE) or set(facts) != set(FRESH):
        raise ValueError("wrong or reused families")
    all_facts = historical | facts
    raw, callers, operation, patterns, signatures = {}, {}, {}, {}, {}
    for name, record in all_facts.items():
        path = DATA / ("fresh" if name in facts else "base") / (name + ".java")
        raw[name] = digest(path)
        callers[name], patterns[name] = templates(path)
        operation[name] = {v["ast"] for v in record["source"].values()}
        signatures[name] = {f"{name}.{m}()V" for m in record["source"]}
        signatures[name].update(f"{name}.{s}(L{name};Z)V" for s in record["sites"])
        if not callers[name] or not operation[name]:
            raise ValueError("missing methods " + name)
        if name in facts:
            print(name, raw[name], record["tree"], len(record["source"]), len(record["sites"]))
    print("facts", digest(fixed))
    for a, b in combinations(all_facts, 2):
        if a not in facts and b not in facts:
            continue
        if raw[a] == raw[b] or all_facts[a]["tree"] == all_facts[b]["tree"]:
            raise ValueError("duplicate source or family tree " + a + "/" + b)
        if signatures[a] & signatures[b] or operation[a] & operation[b]:
            raise ValueError("overlapping signatures or operation trees " + a + "/" + b)
        if patterns[a] != patterns[b] or len(patterns[a]) != 5:
            raise ValueError("unexpected caller patterns " + a + "/" + b)
        print(a, b, "shared operation trees, caller bodies, prefix-free patterns:",
              len(operation[a] & operation[b]), len(callers[a] & callers[b]),
              len(patterns[a] & patterns[b]))


def replay():
    from audit import audit, contrasts
    from audit33 import verify_aggregates
    from audit34 import audit as audit_risk
    folder = HERE / "p35"
    seal = read(folder / "seal.json")
    for name in ("predictions", "registration", "model"):
        if digest(folder / (name + ".json")) != seal[name]:
            raise ValueError("seal mismatch " + name)
    rows = read(folder / "predictions.json")
    result = read(folder / "result.json")
    gold = read(DATA / "fresh/gold.json")
    expected = audit(rows, gold, result, families=FRESH)
    verify_aggregates(rows, gold, result)
    contrasts(expected, result)
    count = audit_risk(rows, gold, result["risk"], families=FRESH)
    print("verified", len(rows), "predictions,", len(expected), "groups,", count, "curve points")


if __name__ == "__main__":
    if len(sys.argv) == 1:
        rebuild()
    elif sys.argv[1:] == ["replay"]:
        replay()
    else:
        raise SystemExit("audit35.py [replay]")
