"""Read-only audit of family-wise risk curves. No scoring implementation imports."""
import json
from collections import defaultdict
from fractions import Fraction
from hashlib import sha256
from math import isclose
from pathlib import Path
from random import Random

HERE = Path(__file__).resolve().parent
SEED = 3401


def read(path):
    return json.loads(path.read_bytes())


def verify(path, actual, expected):
    if isinstance(expected, dict):
        for key, value in expected.items():
            verify(f"{path}.{key}", actual[key], value)
        return
    if isinstance(expected, Fraction):
        ok = type(actual) in (float, int) and isclose(actual, expected, rel_tol=1e-12)
    else:
        ok = type(actual) is type(expected) and actual == expected
    if not ok:
        raise ValueError(f"{path}: {actual!r} != {expected!r}")


def point(family, truths, predictions, order, k):
    selected = order[:k]
    active = set(selected)
    known = set(order)
    positive = {i for i in known if truths[i]}
    flagged = {i for i in active if predictions[i]["pred"]}
    pending = known - active
    errors = len((positive ^ flagged) & active)

    def matrix(population):
        return dict(tp=len(positive & flagged), fp=len(flagged - positive),
                    tn=len(population - positive - flagged),
                    fn=len((positive - flagged) & population))

    return dict(k=k, coverage=Fraction(k, len(known)) if known else None,
                decidedOnly=matrix(active), endToEnd=matrix(known),
                risk=Fraction(errors, k) if k else None, errors=errors,
                fn=len(positive - flagged), skipPositive=len(pending & positive),
                skipNegative=len(pending - positive), accepted=selected,
                queue=[dict(family=family, id=i) for i in sorted(pending)],
                reviewCount=len(pending), seconds=None)


def audit(rows, gold, risk, *, front="source", arm="full", families=None):
    """Check a frozen study with binary decisions and no timed review sessions."""
    roles = defaultdict(dict)
    for row in rows:
        if (row["front"], row["arm"], row["layer"]) != (front, arm, "role"):
            continue
        family, name = row["family"], row["id"]
        if name in roles[family]:
            raise ValueError(f"duplicate {family}.{name}")
        roles[family][name] = row
    verify("risk", risk, dict(seed=SEED, calibration=None))
    if not roles or not risk["calibrationReason"]:
        raise ValueError("missing population or calibration explanation")
    verify("families", set(risk["families"]), set(roles))
    if families is not None:
        verify("split", set(roles), set(families))
    totals = defaultdict(list)
    count = 0
    for family, predictions in sorted(roles.items()):
        truths = gold[family]
        names = {k for k in truths if not (k.startswith("s") and k[1:].isdigit())}
        verify(family + ".roles", set(predictions), names)
        known = sorted(k for k in names if truths[k] is not None)
        unknown = sorted(names - set(known))
        if any(type(predictions[i]["pred"]) is not bool for i in known):
            raise ValueError(f"{family}: unrankable decision")
        target = 4 * len(known) // 5
        data = risk["families"][family]
        verify(family, data, dict(n=len(known), unknown=unknown, targetK=target))
        random = sorted(names)
        Random(SEED).shuffle(random)
        random = [i for i in random if truths[i] is not None]
        ranked = sorted(known, key=lambda i: -predictions[i]["confidence"])
        for strategy, order in (("confidence", ranked), ("random", random)):
            curve = data[strategy]
            verify(strategy + ".length", len(curve), len(known) + 1)
            for k, observed in enumerate(curve):
                expected = point(family, truths, predictions, order, k)
                verify(f"{family}.{strategy}[{k}]", observed, expected)
                if not observed["timeReason"]:
                    raise ValueError("missing timing explanation")
                if k == target:
                    totals[strategy].append(expected)
                count += 1
    for strategy, points in totals.items():
        means = {key: Fraction(sum(p[key] for p in points), len(points))
                 for key in ("errors", "fn")}
        verify(strategy, risk["targetMeans"][strategy], dict(**means, seconds=None))
    return count


def main():
    gold = read(HERE.parents[1] / "fixtures/role-study/base/gold.json")
    for label, prefix in (("dev", "Dev"), ("eval", "Eval")):
        folder = HERE / "p34" / label
        raw = (folder / "predictions.json").read_bytes()
        seal = read(folder / "seal.json")
        verify("predictions", sha256(raw).hexdigest(), seal["predictions"])
        risk = read(folder / "result.json")["risk"]
        n = audit(json.loads(raw), gold, risk, families=[prefix + "A", prefix + "B"])
        print(label, n, "curve points verified", risk["targetMeans"])


if __name__ == "__main__":
    main()
