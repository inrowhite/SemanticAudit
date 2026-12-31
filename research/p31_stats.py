"""Offline supplementary metrics for small P31 arithmetic fixtures."""

from collections import Counter, defaultdict
from fractions import Fraction
from itertools import product
from math import comb



def _rows(data, width, name):
    seen = set()
    for row in data:
        if (not isinstance(row, list) or len(row) != width
                or not all(isinstance(v, str) and v.strip() for v in row)):
            raise ValueError(f"{name}: invalid row {row!r}")
        if row[0] in seen:
            raise ValueError(f"{name}: duplicate {row[0]}")
        seen.add(row[0])
        yield row


def _clusters(rows):
    def pairs(items):
        return sum(comb(n, 2) for n in Counter(items).values())

    labels = [(actual, predicted) for _, actual, predicted in _rows(rows, 3, "clusters")]
    total = comb(len(labels), 2)
    actual = pairs(a for a, _ in labels)
    predicted = pairs(b for _, b in labels)
    shared = pairs(labels)
    denominator = (actual + predicted) * total - 2 * actual * predicted
    return {
        "members": len(labels), "pairs": total, "actual_pairs": actual,
        "predicted_pairs": predicted, "shared_pairs": shared,
        "ari": (2 * (shared * total - actual * predicted) / denominator
                if denominator else None),
        "pair_f1": 2 * shared / (actual + predicted) if actual + predicted else None,
        "ari_reason": None if denominator else "degenerate_partition",
        "pair_f1_reason": None if actual + predicted else "no_positive_pairs",
    }


def supplement(reference):
    """Aggregate two explicitly registered toy populations, without fitting."""
    if (set(reference) != {"version", "clusters", "positive_sites"}
            or reference["version"] != "p31-stats-v1"):
        raise ValueError("p31-stats-v1: invalid reference")
    counts = defaultdict(lambda: {"positive": 0, "candidate": Counter(), "control": Counter()})
    queue = []
    for site, family, candidate, control in _rows(reference["positive_sites"], 4, "positive_sites"):
        if not {candidate, control} <= {"hit", "miss", "abstain"}:
            raise ValueError(f"invalid decision at {site}")
        counts[family]["positive"] += 1
        counts[family]["candidate"][candidate] += 1
        counts[family]["control"][control] += 1
        if candidate in {"hit", "abstain"}:
            queue.append(site)
    k = len(counts)
    means = {}
    for arm in ("candidate", "control"):
        recalls = [Fraction(row[arm]["hit"], row["positive"]) for row in counts.values()]
        means[arm] = sum(recalls) / k if k else None
    differences = [Fraction(row["candidate"]["hit"] - row["control"]["hit"], row["positive"])
                   for row in counts.values()]
    interval = None
    reason = "insufficient_independent_families" if k < 2 else "enumeration_limit"
    if 2 <= k <= 6:
        draws = sorted(sum(draw) / k for draw in product(differences, repeat=k))
        # Inverse empirical CDF: ceil(n * p) - 1 at p = 1/40 and 39/40.
        interval = [float(draws[(len(draws) * numerator - 1) // 40])
                    for numerator in (1, 39)]
        reason = None
    return {
        "version": reference["version"], "clusters": _clusters(reference["clusters"]),
        "family_count": k, "positive_sites": len(reference["positive_sites"]),
        "families": dict(counts),
        "macro_recall": {arm: float(v) if v is not None else None for arm, v in means.items()},
        "recall_delta": float(sum(differences) / k) if k else None,
        "paired_bootstrap_95": interval, "interval_reason": reason,
        "review_sites": sorted(queue), "review_count": len(queue),
        "review_seconds": {"value": None, "reason": "no_review_sessions"},
        "calibration": {"value": None, "reason": "no_probabilities"},
        "resources": {"value": None, "reason": "no_instrumented_run"},
    }
