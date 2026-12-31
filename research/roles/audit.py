"""Independent read-only audit of frozen role-study outputs (stdlib only)."""
import json
import math
from collections import Counter, defaultdict
from fractions import Fraction
from itertools import combinations, permutations
from pathlib import Path


HERE = Path(__file__).resolve().parent
DATA = HERE.parents[1] / "fixtures" / "role-study"


def load(path):
    return json.loads(path.read_bytes())


def check(where, actual, expected):
    if isinstance(expected, Fraction):
        equal = type(actual) in (int, float) and math.isclose(
            actual, expected, rel_tol=1e-12, abs_tol=1e-14)
    else:
        equal = type(actual) is type(expected) and actual == expected
    if not equal:
        raise ValueError(f"{where}: got {actual!r}, expected {expected!r}")


def truth(row, gold):
    labels = gold[row["family"]]
    if row["layer"] in ("role", "site"):
        return labels[row["id"]]
    a, b = (labels[name] for name in row["id"].split("/"))
    if a is None or b is None:
        return None
    if row["layer"] == "pair":
        return a == b
    if row["layer"] == "rule":
        return a and not b
    raise ValueError(row)


def summary(cells):
    """Treat abstentions as incorrect for accuracy and unflagged for overall FP/FN."""
    total = sum(cells.values())
    tp, fp = cells[True, True], cells[False, True]
    tn, fn = cells[False, False], cells[True, False]
    pos, neg = cells[True, None], cells[False, None]
    known = tp + fp + tn + fn + pos + neg
    decided = known - pos - neg
    return dict(total=total, unknown=total-known, decided=decided,
                correct=tp+tn, wrong=fp+fn, tp=tp, fp=fp, tn=tn+neg, fn=fn+pos,
                coverage=Fraction(decided, known) if known else None,
                accuracy=Fraction(tp+tn, known) if known else None)


def required(gold, families):
    """Derive the complete evaluation universe even if every arm omits the same unit."""
    units = defaultdict(set)
    for family in families:
        names = sorted(gold[family])
        sites = [k for k in names if k.startswith("s") and k[1:].isdigit()]
        ops = sorted(set(names) - set(sites))
        units["role"].update((family, k) for k in ops)
        units["site"].update((family, k) for k in sites)
        units["pair"].update((family, "/".join(ab)) for ab in combinations(ops, 2))
        units["rule"].update((family, "/".join(ab)) for ab in permutations(ops, 2))
    return units


def audit(rows, gold, report, families=("EvalA", "EvalB")):
    groups = defaultdict(Counter)
    members = defaultdict(set)
    for row in rows:
        arm, front, layer = row["arm"], row["front"], row["layer"]
        key = f"{front}:{arm}:{layer}"
        uid = row["family"], row["variant"], row["id"]
        if uid in members[key]:
            raise ValueError(f"duplicate {key}: {uid}")
        members[key].add(uid)
        y, pred = truth(row, gold), row["pred"]
        if any(x is not None and type(x) is not bool for x in (y, pred)):
            raise ValueError(f"bad label or decision {key}: {uid}")
        groups[key][y, pred] += 1
    check("group ids", set(report["groups"]), set(groups))
    expected = {}
    universe = {}
    required_units = required(gold, families)
    for key, counts in groups.items():
        layer = key.split(":")[-1]
        canonical = universe.setdefault(layer, members[key])
        if canonical != members[key]:
            raise ValueError(f"{key} differing units: {canonical ^ members[key]}")
        observed = {(f, "/".join(sorted(i.split("/"))) if layer == "pair" else i)
                    for f, _, i in canonical}
        check(key + " unit count", len(canonical), len(required_units[layer]))
        check(key + " unit differences", observed ^ required_units[layer], set())
        expected[key] = summary(counts)
        for metric, value in expected[key].items():
            check(key + "." + metric, report["groups"][key][metric], value)
    check("layers", set(universe), {"role", "rule", "site", "pair"})
    return expected


def contrasts(expected, report):
    keys = {key.replace(":only_", ":") for key in expected if ":only_" in key}
    check("contrast keys", set(report["deltas"]), keys)
    for key in sorted(keys):
        front, feature, layer = key.split(":")
        for metric, new, base in (("add", "only_" + feature, "empty"),
                                  ("remove", "without_" + feature, "full")):
            a, b = [expected[f"{front}:{arm}:{layer}"]["accuracy"] for arm in (new, base)]
            check(key + "." + metric, report["deltas"][key][metric],
                  None if None in (a, b) else a - b)


def main():
    folder = HERE / "p32"
    gold = load(DATA / "base/gold.json")
    rows = load(folder / "predictions.json")
    report = load(folder / "result.json")
    expected = audit(rows, gold, report)
    contrasts(expected, report)
    print(f"verified {len(rows)} rows, {len(expected)} groups, {2*len(report['deltas'])} contrasts")


if __name__ == "__main__":
    main()
