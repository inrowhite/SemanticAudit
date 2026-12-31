"""Fixed-coverage RQ4 scoring for already frozen source-role predictions."""
from collections import Counter
from math import isfinite
from random import Random
import re

SEED = 3401
STRATEGIES = ("confidence", "random")


def _point(family, ordered, k, labels):
    accepted = [row["id"] for row in ordered[:k]]
    queued = sorted(row["id"] for row in ordered[k:])
    pairs = Counter((labels[row["id"]], row["pred"]) for row in ordered[:k])
    decided = dict(tp=pairs[True, True], fp=pairs[False, True],
                   tn=pairs[False, False], fn=pairs[True, False])
    pos = sum(labels[key] for key in queued)
    neg = len(queued) - pos
    total = dict(decided)
    total["fn"] += pos
    total["tn"] += neg
    errors = decided["fp"] + decided["fn"]
    return dict(k=k, coverage=k / len(ordered) if ordered else None,
                decidedOnly=decided, endToEnd=total, errors=errors,
                risk=errors / k if k else None, fn=total["fn"],
                skipPositive=pos, skipNegative=neg, accepted=accepted,
                queue=[dict(family=family, id=key) for key in queued],
                reviewCount=len(queued), seconds=None, timeReason="no_blind_review_session")


def evaluate(rows, gold):
    """Score all known prefixes separately for each family; never impute unknowns."""
    indexed = {family: {} for family in gold}
    arms = set()
    for row in rows:
        family, key = row["family"], row["id"]
        if row["front"] != "source" or row["layer"] != "role" or row["arm"] not in ("combined", "full"):
            raise ValueError("expected source roles")
        arms.add(row["arm"])
        if len(arms) > 1:
            raise ValueError("mixed predictors")
        if family not in indexed or key not in gold[family] or key in indexed[family]:
            raise ValueError(f"unexpected or duplicate role {family}.{key}")
        truth = gold[family][key]
        if type(truth) not in (bool, type(None)) or type(row["pred"]) not in (bool, type(None)):
            raise ValueError(f"invalid role {family}.{key}")
        if truth is not None and row["pred"] is None:
            raise ValueError(f"fixed coverage needs a prediction for {family}.{key}")
        c = row["confidence"]
        if type(c) not in (float, int) or not isfinite(c) or not 0 <= c <= 1:
            raise ValueError(f"invalid confidence {family}.{key}")
        indexed[family][key] = row
    families = {}
    for family, labels in sorted(gold.items()):
        ids = sorted(key for key in labels if not re.fullmatch(r"s\d+", key))
        if set(ids) != indexed[family].keys():
            raise ValueError(f"role membership {family}: {sorted(set(ids) ^ indexed[family].keys())}")
        unknown = [key for key in ids if labels[key] is None]
        shuffled = [indexed[family][key] for key in ids]
        ranked = sorted(shuffled, key=lambda row: (-row["confidence"], row["id"]))
        Random(SEED).shuffle(shuffled)
        ranked = [r for r in ranked if labels[r["id"]] is not None]
        shuffled = [r for r in shuffled if labels[r["id"]] is not None]
        n = len(ranked)
        summary = dict(n=n, unknown=unknown, targetK=4*n//5)
        for strategy, ordered in zip(STRATEGIES, (ranked, shuffled)):
            summary[strategy] = [_point(family, ordered, k, labels) for k in range(n + 1)]
        families[family] = summary
    means = {}
    for strategy in STRATEGIES:
        points = [f[strategy][f["targetK"]] for f in families.values() if f["n"]]
        means[strategy] = {field: sum(p[field] for p in points) / len(points) if points else None
                           for field in ("errors", "fn")}
        means[strategy]["seconds"] = None
    return dict(seed=SEED, calibration=None, calibrationReason="margin_not_probability",
                families=families, targetMeans=means)
