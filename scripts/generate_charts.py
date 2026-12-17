#!/usr/bin/env python3
"""
Regenerate the light and dark benchmark charts in docs/ using matplotlib.

Usage:
    # Render using the default recorded numbers
    python scripts/generate_charts.py

    # Or pipe fresh `./gradlew benchmark` output directly:
    ./gradlew benchmark --console=plain | python scripts/generate_charts.py --stdin
"""

import argparse
import re
import sys
from pathlib import Path

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt
import numpy as np

ROOT = Path(__file__).resolve().parent.parent
OUT_DIR = ROOT / "docs"

DEFAULT_SCENARIOS = [
    "Chat template (cached, same resolver)",
    "Simple styled chat (cached)",
    "Gradient + bold + emoji (cached)",
    "Legacy + hex + MiniMessage (cached)",
    "Unique plain text (0% cache hit)",
    "Unique tagged (0% cache, thrashing)",
    "Fallback: Modifying tag (cached)",
    "Fallback: Modifying tag (0% cache)",
]
DEFAULT_ADV_NS = [22665, 2749, 4946, 6919, 541, 5154, 2818, 2810]
DEFAULT_FMM_NS = [1076, 158, 748, 978, 41, 854, 3574, 4101]
DEFAULT_ADV_B = [76448, 9616, 22824, 24576, 3160, 19500, 10600, 10408]
DEFAULT_FMM_B = [3368, 1304, 4760, 3896, 88, 3740, 11368, 12820]

ROW_RE = re.compile(
    r"^\|\s*(.+?)\s*\|\s*([\d,]+)\s*ns\s*\|\s*([\d,]+)\s*ns\s*\|[^|]+\|\s*([\d,]+)\s*B\s*\|\s*([\d,]+)\s*B\s*\|"
)


def parse_benchmark_table(text: str):
    scenarios, adv_ns, fmm_ns, adv_b, fmm_b = [], [], [], [], []
    for line in text.splitlines():
        m = ROW_RE.match(line.strip())
        if not m:
            continue
        scenarios.append(m.group(1).strip())
        adv_ns.append(int(m.group(2).replace(",", "")))
        fmm_ns.append(int(m.group(3).replace(",", "")))
        adv_b.append(int(m.group(4).replace(",", "")))
        fmm_b.append(int(m.group(5).replace(",", "")))
    if not scenarios:
        raise SystemExit("No benchmark table rows found in input.")
    return scenarios, adv_ns, fmm_ns, adv_b, fmm_b


def render_chart(
    output_path: Path,
    title: str,
    xlabel: str,
    scenarios: list[str],
    adv_vals: list[int],
    fmm_vals: list[int],
    unit: str,
    dark: bool,
) -> None:
    if dark:
        bg, fg, muted = "#0d1117", "#e6edf3", "#8b949e"
        grid, spine = "#21262d", "#30363d"
        adv_color, fmm_color = "#d96b43", "#4c9aff"
        gain_color, loss_color = "#56d364", "#f85149"
    else:
        bg, fg, muted = "#ffffff", "#1f2328", "#57606a"
        grid, spine = "#e5e7eb", "#d0d7de"
        adv_color, fmm_color = "#d95f3b", "#2563eb"
        gain_color, loss_color = "#15803d", "#cf222e"

    fig, ax = plt.subplots(figsize=(9.2, 5.2), dpi=200)
    fig.patch.set_facecolor(bg)
    ax.set_facecolor(bg)

    y = np.arange(len(scenarios))
    bar_h = 0.34

    ax.barh(y - bar_h / 2, adv_vals, height=bar_h, label="Adventure MiniMessage 5.2.0", color=adv_color, zorder=3)
    ax.barh(y + bar_h / 2, fmm_vals, height=bar_h, label="FlectoneMiniMessage", color=fmm_color, zorder=3)

    ax.invert_yaxis()
    ax.set_yticks(y)
    ax.set_yticklabels(scenarios, fontsize=9.5, color=fg)

    max_val = max(max(adv_vals, default=1), max(fmm_vals, default=1))
    ax.set_xlim(0, max_val * 1.28)
    ax.xaxis.grid(True, linestyle="--", linewidth=0.75, color=grid, zorder=0)
    ax.set_axisbelow(True)

    ax.set_xlabel(xlabel, fontsize=9.5, color=muted, labelpad=8)
    ax.set_title(title, fontsize=12.5, fontweight="bold", color=fg, loc="left", pad=14)

    for s in ("top", "right"):
        ax.spines[s].set_visible(False)
    for s in ("left", "bottom"):
        ax.spines[s].set_color(spine)
        ax.spines[s].set_linewidth(0.9)

    ax.tick_params(axis="x", colors=muted, labelsize=9)
    ax.tick_params(axis="y", length=0, pad=8)
    ax.xaxis.set_major_formatter(plt.FuncFormatter(lambda v, _: f"{int(v):,}"))

    pad = max_val * 0.014
    for i, (av, fv) in enumerate(zip(adv_vals, fmm_vals)):
        pct = ((fv - av) / av) * 100.0 if av > 0 else 0.0
        ax.text(av + pad, y[i] - bar_h / 2, f"{av:,} {unit}", va="center", ha="left", fontsize=8.5, color=muted)
        ax.text(
            fv + pad,
            y[i] + bar_h / 2,
            f"{fv:,} {unit} ({pct:+.1f}%)",
            va="center",
            ha="left",
            fontsize=8.5,
            fontweight="bold",
            color=loss_color if fv > av else gain_color,
        )

    leg = ax.legend(loc="lower right", frameon=True, fontsize=8.5, facecolor=bg, edgecolor=spine)
    for text in leg.get_texts():
        text.set_color(fg)

    fig.tight_layout()
    fig.savefig(output_path, dpi=200, facecolor=bg)
    plt.close(fig)


def main() -> None:
    parser = argparse.ArgumentParser(description="Generate benchmark PNG charts via matplotlib.")
    parser.add_argument("--stdin", action="store_true", help="Read `./gradlew benchmark` output from stdin.")
    args = parser.parse_args()

    if args.stdin:
        scenarios, adv_ns, fmm_ns, adv_b, fmm_b = parse_benchmark_table(sys.stdin.read())
    else:
        scenarios = DEFAULT_SCENARIOS
        adv_ns, fmm_ns = DEFAULT_ADV_NS, DEFAULT_FMM_NS
        adv_b, fmm_b = DEFAULT_ADV_B, DEFAULT_FMM_B

    OUT_DIR.mkdir(parents=True, exist_ok=True)
    render_chart(OUT_DIR / "benchmark-cpu-light.png", "CPU Latency (ns/op, lower is better)", "Nanoseconds per operation (ns/op)", scenarios, adv_ns, fmm_ns, "ns", dark=False)
    render_chart(OUT_DIR / "benchmark-cpu-dark.png", "CPU Latency (ns/op, lower is better)", "Nanoseconds per operation (ns/op)", scenarios, adv_ns, fmm_ns, "ns", dark=True)
    render_chart(OUT_DIR / "benchmark-memory-light.png", "Heap Allocations (bytes/op, lower is better)", "Allocated bytes per operation (B/op)", scenarios, adv_b, fmm_b, "B", dark=False)
    render_chart(OUT_DIR / "benchmark-memory-dark.png", "Heap Allocations (bytes/op, lower is better)", "Allocated bytes per operation (B/op)", scenarios, adv_b, fmm_b, "B", dark=True)
    print(f"Charts saved to {OUT_DIR}")


if __name__ == "__main__":
    main()
