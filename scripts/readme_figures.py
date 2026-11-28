"""Regenerate the README figures with Matplotlib from the repository root."""

import csv
import json
from pathlib import Path

import matplotlib

matplotlib.use("Agg")
from matplotlib import pyplot as plt
from matplotlib.collections import LineCollection

from bus_line_map import SCENARIO, build

OUTPUT = Path("docs/img")
STUDY = Path("docs/calibration-data/base-case1-v2026.2-check")
PAPER, INK, MUTED = "#f4f7f6", "#182e39", "#465c66"
COLORS = ("#2563c9", "#d2462c", "#12855a", "#a2338c", "#b67800")


def road_segments(path):
    """Convert the interactive map's SVG path into Matplotlib line segments."""
    return [
        [tuple(map(float, point.split())) for point in segment.split("L")]
        for segment in path.removeprefix("M").split(" M")
    ]


def bus_map():
    data = build(
        (SCENARIO / "network.xml.gz").read_bytes(),
        (SCENARIO / "transitSchedule.xml.gz").read_bytes(),
    )
    if data["unpaired"]:
        raise ValueError(f"Unpaired bus directions: {data['unpaired']}")
    lines = list(zip(data["pairs"], COLORS, strict=True))

    fig = plt.figure(figsize=(10.4, 6.4), facecolor=PAPER)
    ax = fig.add_axes((0.33, 0.055, 0.65, 0.89), facecolor="#e6eeed")
    ax.set_aspect("equal", adjustable="box")
    ax.set(xticks=[], yticks=[], xlim=(1550, 11650), ylim=(15350, 3940))
    for spine in ax.spines.values():
        spine.set_visible(False)

    for layer, color, width in (("car", "#aebfc1", 0.39), ("bus", "#91a7ab", 0.55)):
        ax.add_collection(LineCollection(road_segments(data[layer]), colors=color, linewidths=width))
    for pair, color in lines:
        for direction in pair["dirs"]:
            ax.add_collection(LineCollection([direction["path"]], colors=color, linewidths=2.1))
            x, y = zip(*(stop["xy"] for stop in direction["stops"]))
            ax.scatter(x, y, s=10, c=color, edgecolors="white", linewidths=0.5, zorder=3)

    ax.annotate("N", xy=(0.945, 0.86), xytext=(0.945, 0.95), xycoords="axes fraction",
                ha="center", va="bottom", color=INK,
                arrowprops=dict(arrowstyle="<|-", color=INK, linewidth=1.35))
    ax.hlines(14830, 1975, 2975, color=INK, linewidth=1.5)
    ax.vlines((1975, 2975), 14765, 14895, color=INK, linewidth=1.15)
    ax.text(2475, 14725, "1 km", color=INK, fontsize=9, ha="center", va="bottom")

    fig.text(0.045, 0.91, "MATSim base scenario", color=MUTED, fontsize=11)
    fig.text(0.045, 0.753, "Sioux Falls\nbus network",
             color=INK, fontsize=29, fontweight="bold", linespacing=1.02)
    fig.text(0.045, 0.69, "South Dakota, USA", color=MUTED, fontsize=12)
    legend = fig.add_axes((0.045, 0.17, 0.24, 0.45))
    legend.set_axis_off()
    entries = [(p["line"].replace("Line", "Line "), c) for p, c in lines]
    entries += [("Scheduled stop", INK), ("Road network", "#aebfc1")]
    for index, (label, color) in enumerate(entries):
        y = 0.94 - index * 0.15
        if label == "Scheduled stop":
            legend.scatter(0.085, y, c=color, s=15, transform=legend.transAxes)
        else:
            legend.plot((0.00, 0.17), (y, y), color=color, linewidth=2.2,
                        transform=legend.transAxes)
        legend.text(0.23, y, label, color=INK, fontsize=11, va="center",
                    transform=legend.transAxes)
    fig.text(0.045, 0.062, "Roads © OpenStreetMap contributors", color=MUTED, fontsize=8)
    fig.savefig(OUTPUT / "siouxfalls-bus-network.png", dpi=150)
    plt.close(fig)


def calibration_chart():
    study = json.loads((STUDY / "study.json").read_text(encoding="utf-8"))
    with (STUDY / "runs/000/000.modestats.csv").open(encoding="utf-8", newline="") as stream:
        final = next(row for row in csv.DictReader(stream, delimiter=";")
                     if int(row["iteration"]) == study["iterations"])
    modes = {"car": "Car", "pt": "Bus", "walk": "Walk"}
    errors = [100 * (float(final[mode]) - study["target"][mode]) for mode in modes]
    tolerance = 100 * study["tolerance"]

    fig, ax = plt.subplots(figsize=(8, 2.9), facecolor=PAPER)
    fig.subplots_adjust(left=0.135, right=0.945, bottom=0.25, top=0.69)
    fig.text(0.06, 0.84, "Mode shares after calibration", color=INK, fontsize=15, fontweight="bold")
    fig.text(0.06, 0.731, "v2026.2 check run · one seed · final iteration", color=MUTED, fontsize=10)
    ax.set_facecolor(PAPER)
    ax.axvspan(-tolerance, tolerance, color="#daeae4", zorder=0)
    ax.axvline(0, color="#647e80", linewidth=1, zorder=1)
    ax.scatter(errors, range(len(modes)), color="#146b62", s=34, zorder=2)
    for row, error in enumerate(errors):
        ax.annotate(f"{error:+.2f}", (error, row), xytext=(8, 0),
                    textcoords="offset points", color=INK, va="center", fontsize=10)
    ax.set_yticks(range(len(modes)), modes.values())
    limit = 1.35 * max(tolerance, *map(abs, errors))
    ax.set(xlim=(-limit, limit), ylim=(len(modes) - 0.55, -0.55), xticks=(-tolerance, 0, tolerance))
    ax.set_xlabel("Difference from Case 1 target (percentage points)", color=MUTED, fontsize=10)
    ax.tick_params(axis="both", length=0, colors=INK, labelsize=10, pad=6)
    for spine in ax.spines.values():
        spine.set_visible(False)
    fig.savefig(OUTPUT / "siouxfalls-calibration-check.png", dpi=150)
    plt.close(fig)


if __name__ == "__main__":
    bus_map()
    calibration_chart()
