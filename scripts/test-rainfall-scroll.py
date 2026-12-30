#!/usr/bin/env python3
"""Check the reading anchor using the actual Compose UI on an Android test device."""

import argparse
import os
import re
import subprocess
import xml.etree.ElementTree as ET
from pathlib import Path


SCALES = ("Día", "Semana", "Mes", "Año")
ANCHOR = "Agrupar por"
FOOTER = "Los gráficos se calculan a partir de las lluvias registradas."
MODE_TITLES = {"period": "Precipitación por período", "accumulated": "Precipitación acumulada"}
REMOTE_XML = "/data/local/tmp/agro-rainfall-scroll.xml"


def tap_point(bounds):
    left, top, right, bottom = map(int, re.findall(r"\d+", bounds))
    return (left + right) // 2, (top + bottom) // 2


def reading_anchor(nodes, at_bottom):
    label = FOOTER if at_bottom else ANCHOR
    if label not in nodes:
        raise AssertionError(f"Reading anchor is no longer visible: {label}")
    return tap_point(nodes[label])[1]


def verify(run_adb, taps, mode, at_bottom, tolerance, batch_size):
    def snapshot():
        run_adb("shell", "uiautomator", "dump", REMOTE_XML)
        xml = ET.fromstring(run_adb("exec-out", "cat", REMOTE_XML))
        parents = {child: node for node in xml.iter() for child in node}
        labels = {
            node.attrib["text"]: node
            for node in xml.iter("node")
            if node.get("text") and node.get("displayed", "true") == "true"
        }
        active_scales = []
        for label in SCALES:
            node = labels.get(label)
            while node is not None and node.get("checkable") != "true" and node.get("selected") != "true":
                node = parents.get(node)
            if node is not None and (node.get("checked") == "true" or node.get("selected") == "true"):
                active_scales.append(label)
        bounds = {label: node.attrib["bounds"] for label, node in labels.items()}
        active = active_scales[0] if len(active_scales) == 1 else None
        return bounds, active

    original, active = snapshot()
    baseline = reading_anchor(original, at_bottom)
    title = MODE_TITLES[mode]
    print(f"Start: anchor y={baseline}, controls y={tap_point(original[ANCHOR])[1]}, {title}", flush=True)
    try:
        nodes = original
        for start in range(0, taps, batch_size):
            if not all(scale in nodes for scale in SCALES) or title not in nodes or active is None:
                raise AssertionError("All scales, one selected scale, and the requested chart mode must be visible")
            count = min(batch_size, taps - start)
            # The first and final scale in every batch differ from the current scale.
            offset = 2 if count == len(SCALES) else 1
            index = (SCALES.index(active) + offset) % len(SCALES)
            requested = [SCALES[(index + step) % len(SCALES)] for step in range(count)]
            commands = []
            for scale in requested:
                x, y = tap_point(nodes[scale])
                commands.append(f"input tap {x} {y}")
            run_adb("shell", "; ".join(commands))
            nodes, active = snapshot()
            completed = start + len(commands)
            print(
                f"{completed} taps: requested={requested[-1]}, selected={active}, "
                f"anchor={nodes.get(FOOTER if at_bottom else ANCHOR)}, controls={nodes.get(ANCHOR)}, "
                f"mode visible={title in nodes}",
                flush=True,
            )
            if active != requested[-1]:
                raise AssertionError(f"Expected scale {requested[-1]} after {completed} taps, found {active}")
            if title not in nodes:
                raise AssertionError(f"Chart mode no longer visible after {completed} taps")
            movement = reading_anchor(nodes, at_bottom) - baseline
            if abs(movement) > tolerance:
                raise AssertionError(f"Reading anchor moved {movement}px after {completed} taps")
    finally:
        run_adb("shell", "rm", "-f", REMOTE_XML)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True, help="ADB serial of an isolated test device")
    parser.add_argument("--taps", type=int, choices=range(20, 51), default=40, metavar="20–50")
    parser.add_argument("--mode", choices=MODE_TITLES, required=True)
    parser.add_argument("--position", choices=("middle", "bottom"), required=True)
    parser.add_argument("--tolerance", type=int, default=20, help="Acceptable reading-anchor movement in screen pixels")
    parser.add_argument("--pace", choices=("rapid", "individual"), default="rapid", help="Sample after four taps or after each tap")
    parser.epilog = "Use synthetic data. Open rainfall summary, pick a period and scroll until the scale controls and chart title are visible."
    args = parser.parse_args()
    adb = Path(os.environ["ANDROID_HOME"]) / "platform-tools" / "adb" if "ANDROID_HOME" in os.environ else "adb"

    def run_adb(*command):
        return subprocess.check_output([adb, "-s", args.serial, *command], timeout=15)

    batch_size = len(SCALES) if args.pace == "rapid" else 1
    verify(run_adb, args.taps, args.mode, args.position == "bottom", args.tolerance, batch_size)


if __name__ == "__main__":
    main()
