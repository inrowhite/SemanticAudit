"""Independent P33 audit. No training or scoring modules are loaded."""
from collections import Counter, defaultdict
import json
from fractions import Fraction
from hashlib import sha256

from audit import DATA, HERE, audit, check, load, summary, truth


def score(cells):
    metrics = summary(cells)
    p, f, n = (metrics[key] for key in ("tp", "fp", "fn"))
    metrics.update(skipPositive=cells[True, None], skipNegative=cells[False, None],
                   precision=Fraction(p, p+f) if p+f else None,
                   recall=Fraction(p, p+n) if p+n else None,
                   f1=Fraction(2*p, 2*p+f+n) if 2*p+f+n else None)
    return metrics


def verify_aggregates(rows, gold, report):
    bins = defaultdict(lambda: defaultdict(Counter))
    for row in rows:
        front, arm, layer = row["front"], row["arm"], row["layer"]
        decision = truth(row, gold), row["pred"]
        key = f"{front}:{arm}:{layer}"
        bins["groups"][key][decision] += 1
        bins["families"][key + ":" + row["family"]][decision] += 1
        bins["buckets"][key + ":" + row["bucket"]][decision] += 1
        if layer == "role":
            bins["variants"][f"{front}:{arm}:" + row["variant"]][decision] += 1
    for section, items in bins.items():
        check(section, set(report[section]), set(items))
        for key, table in items.items():
            for name, value in score(table).items():
                check(f"{section}.{key}.{name}", report[section][key][name], value)


def direction(row, facts):
    """Independently project arithmetic direction into the four prediction layers."""
    ops = facts[row["front"]]
    direction_map = {"increase": True, "decrease": False, "read": None}
    name = row["id"]
    if row["layer"] == "site":
        site = facts["sites"][name]
        first, *after = [direction_map[ops[k]["behavior"]] for k in site["calls"]]
        if first is not True or any(k is not False for k in after):
            raise ValueError(f"unsupported controlled site: {site}")
        return site["path"] in {"other", "conditional", "missing"}
    values = [direction_map[ops[k]["behavior"]] for k in name.split("/")]
    if None in values:
        return None
    if row["layer"] == "role":
        return values[0]
    if row["layer"] == "rule":
        return values == [True, False]
    return len(set(values)) == 1


def resources(data, arms, rows):
    for file, digest in data["sha256"].items():
        folder = HERE if file.endswith(".py") else HERE / "p33"
        check(file, sha256((folder / file).read_bytes()).hexdigest(), digest)
    results = {e["front"] + ":" + e["arm"]: e for e in data["results"]}
    check("resource groups", set(results), arms)
    check("resource count", len(data["results"]), len(arms))
    for key, entry in results.items():
        subset = [r for r in rows if r["front"] + ":" + r["arm"] == key]
        encoded = json.dumps(subset, ensure_ascii=False, sort_keys=True,
                             separators=(",", ":"), allow_nan=False).encode()
        check(key + " digest", entry["rows_sha256"], sha256(encoded).hexdigest())
        check(key + " n", entry["n"], len(subset))
        check(key + " groups", entry["by_layer"], dict(Counter(r["layer"] for r in subset)))
        check(key + " families", entry["families"], sorted({r["family"] for r in subset}))
        times = entry["wall_ns"]
        check(key + " times", len(times), 5)
        if any(type(t) is not int or t <= 0 for t in times + [entry["peak_bytes"]]):
            raise ValueError(f"nonpositive measurement: {key}")
        check(key + " median", entry["median_ns"], sorted(times)[2])


def main():
    folder = HERE / "p33"
    seal = load(folder / "seal.json")
    for name in ("predictions", "registration", "model"):
        check(name, sha256((folder / (name + ".json")).read_bytes()).hexdigest(), seal[name])
    rows = load(folder / "predictions.json")
    gold = load(DATA / "base/gold.json")
    report = load(folder / "result.json")
    fit, blind = load(folder / "fit.json"), load(folder / "blind.json")
    for name in ("fit.json", "blind.json"):
        check(name, (folder / name).read_bytes(), (HERE / "p32" / name).read_bytes())
    check("split", set(fit) & set(blind), set())
    check("empty buckets", set(report["missingBuckets"]), {"1-5", "6-20", "21+"})
    check("excluded", set(seal["notes"]), {"pretrained", "bytecode:ast", "bytecode:graph"})
    if not all(reason.startswith("not_run: ") for reason in seal["notes"].values()):
        raise ValueError("missing reason")
    audit(rows, gold, report)
    verify_aggregates(rows, gold, report)
    strong = 0
    for row in rows:
        # All training owners differ from evaluation owners in this fixed split.
        if not row["signature"].startswith(row["family"] + "."):
            raise ValueError(row["signature"])
        check("bucket", row["bucket"], "0")
        if row["arm"] == "behavior":
            check(row["id"], row["pred"], direction(row, blind[row["family"]]))
            strong += 1
    if not strong:
        raise ValueError("missing behavior")
    arms = {r["front"] + ":" + r["arm"] for r in rows}
    common = {"exact", "tfidf", "sparse", "behavior", "combined"}
    required = {f"{front}:{a}" for front in ("source", "bytecode") for a in common}
    check("arms", arms, required | {"source:ast", "source:graph"})
    measurements = load(folder / "resources.json")
    check("unavailable", measurements["not_run"], seal["notes"])
    resources(measurements, arms, rows)
    print(f"verified {len(rows)} rows, {len(report['buckets'])} buckets, "
          f"{strong} behavior decisions, {len(arms)} resource groups")


if __name__ == "__main__":
    main()
