"""P33 isolated inference measurement. Inputs are the model and blind facts only."""
from collections import Counter
import gc
from hashlib import sha256
import json
import os
import platform
from statistics import median
import subprocess
import sys
from time import get_clock_info, perf_counter_ns
import tracemalloc

from core import HOME, TRAIN, EVAL, checksum, read, validate_split, write
from protocol import check_units
from study import ARMS, FOLDER, NOTES, run_arm


def inputs():
    return {p.name: checksum(p) for p in (
        HOME / "study.py", HOME / "baselines.py", HOME / "core.py", HOME / "protocol.py",
        HOME / "bench.py", HOME / "variants.json", FOLDER / "model.json", FOLDER / "blind.json")}


def measure(front, arm):
    pin = inputs()
    model, facts = read(FOLDER / "model.json"), read(FOLDER / "blind.json")
    validate_split(facts, EVAL)
    if model["train"] != list(TRAIN) or tracemalloc.is_tracing():
        raise ValueError("unexpected training split or tracing already enabled")
    reference = run_arm(model, facts, front, arm)
    check_units(reference, facts, {front: [arm]})
    times = []
    for _ in range(5):
        gc.collect()
        start = perf_counter_ns()
        rows = run_arm(model, facts, front, arm)
        elapsed = perf_counter_ns() - start
        if rows != reference:
            raise ValueError("timed predictions changed")
        times.append(elapsed)
        del rows
    gc.collect()
    tracemalloc.start()
    try:
        rows = run_arm(model, facts, front, arm)
        peak = tracemalloc.get_traced_memory()[1]
    finally:
        tracemalloc.stop()
    if rows != reference or inputs() != pin:
        raise ValueError("memory trial predictions or files changed")
    data = json.dumps(rows, sort_keys=True, ensure_ascii=False, allow_nan=False,
                      separators=(",", ":")).encode()
    return dict(inputs=pin, front=front, arm=arm, n=len(reference),
                by_layer=Counter(row["layer"] for row in rows), families=sorted(facts),
                wall_ns=times, median_ns=median(times), peak_bytes=peak,
                rows_sha256=sha256(data).hexdigest())


def main():
    pin = inputs()
    results = []
    for front, arms in ARMS.items():
        for arm in arms:
            output = subprocess.check_output(
                [sys.executable, "-B", __file__, front, arm],
                env={**os.environ, "PYTHONHASHSEED": "0"})
            record = json.loads(output)
            if record.pop("inputs") != pin:
                raise ValueError("inconsistent inputs")
            results.append(record)
    if inputs() != pin:
        raise ValueError("files changed during benchmark")
    write(FOLDER / "resources.json", dict(
        version=1, sha256=pin, results=results, not_run=NOTES,
        environment=dict(os=platform.system(), release=platform.release(),
                         version=platform.version(), arch=platform.machine(),
                         cpus=os.cpu_count(), python=platform.python_version(),
                         implementation=platform.python_implementation(), hash_seed=0,
                         clock=vars(get_clock_info("perf_counter"))),
        protocol=dict(process="per front/arm", warmup=1, timing_trials=5,
                      memory_trials=1, memory="tracemalloc Python allocations only",
                      scope="run_arm including construction of unit rows, no I/O or scoring")))


if __name__ == "__main__":
    if len(sys.argv) == 1:
        main()
    else:
        print(json.dumps(measure(*sys.argv[1:])))
