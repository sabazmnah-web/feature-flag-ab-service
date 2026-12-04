import argparse
import csv
import math
from collections import defaultdict
from pathlib import Path


def normal_cdf(x: float) -> float:
    return 0.5 * (1.0 + math.erf(x / math.sqrt(2.0)))


def two_proportion_z_test(conv_a: int, n_a: int, conv_b: int, n_b: int) -> tuple[float, float]:
    if n_a == 0 or n_b == 0:
        return 0.0, 1.0

    p_a = conv_a / n_a
    p_b = conv_b / n_b
    pooled = (conv_a + conv_b) / (n_a + n_b)

    if pooled == 0.0 or pooled == 1.0:
        return 0.0, 1.0

    se = math.sqrt(pooled * (1.0 - pooled) * (1.0 / n_a + 1.0 / n_b))
    if se == 0.0:
        return 0.0, 1.0

    z = (p_b - p_a) / se
    p_value = 2.0 * (1.0 - normal_cdf(abs(z)))
    return z, p_value


def analyze_events(csv_path: Path, target_flag: str | None = None, conversion_event: str = "conversion") -> None:
    exposures = defaultdict(lambda: defaultdict(set))
    conversions = defaultdict(lambda: defaultdict(set))

    with csv_path.open("r", encoding="utf-8", newline="") as f:
        reader = csv.DictReader(f)
        for row in reader:
            flag_key = (row.get("flag_key") or "").strip()
            user_id = (row.get("user_id") or "").strip()
            variant = (row.get("variant") or "").strip()
            event_type = (row.get("event_type") or "").strip()

            if not flag_key or not user_id or not variant:
                continue
            if target_flag and flag_key != target_flag:
                continue

            if event_type == "exposure":
                exposures[flag_key][variant].add(user_id)
            elif event_type == conversion_event:
                conversions[flag_key][variant].add(user_id)

    all_flags = sorted(set(exposures.keys()) | set(conversions.keys()))
    if not all_flags:
        print(f"No experiment events found in {csv_path}")
        return

    for flag in all_flags:
        n_a = len(exposures[flag]["control"])
        c_a = len(conversions[flag]["control"] & exposures[flag]["control"])

        n_b = len(exposures[flag]["treatment"])
        c_b = len(conversions[flag]["treatment"] & exposures[flag]["treatment"])

        rate_a = (c_a / n_a * 100.0) if n_a > 0 else 0.0
        rate_b = (c_b / n_b * 100.0) if n_b > 0 else 0.0
        lift_pp = rate_b - rate_a

        z_score, p_val = two_proportion_z_test(c_a, n_a, c_b, n_b)
        significant = p_val < 0.05

        print(f"=== Experiment: {flag} ===")
        print(f"  Control   (A): {c_a}/{n_a} users ({rate_a:.2f}%)")
        print(f"  Treatment (B): {c_b}/{n_b} users ({rate_b:.2f}%)")
        print(f"  Difference (B - A): {lift_pp:+.2f} percentage points")
        print(f"  z-score: {z_score:.3f} | p-value: {p_val:.4f} | Significant (p < 0.05): {'YES' if significant else 'NO'}")
        print()


def main() -> None:
    parser = argparse.ArgumentParser(description="Analyze A/B experiment conversion events.")
    parser.add_argument("--input", required=True, help="Path to event log CSV file")
    parser.add_argument("--flag", default=None, help="Optional single flag_key to filter")
    parser.add_argument("--event", default="conversion", help="Event type counted as conversion (default: conversion)")
    args = parser.parse_args()

    analyze_events(Path(args.input), target_flag=args.flag, conversion_event=args.event)


if __name__ == "__main__":
    main()