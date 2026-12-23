#!/usr/bin/env python3
"""ESP32 enclosure for the LUBA 2 AWD, charged without contact at the base — parametric model.

Generates:
  - stl/*.stl            parts to print, already oriented for printing;
  - viewer/luba-esp32-dock.html  self-contained 3D scene (embedded GLB) with a docking animation;
  - a report of dimensions, forces, currents and clearances on standard output (and blocking checks).

Principle: the enclosure is VHB-bonded to the robot's deck. Its lid is a cap closed without screws:
a TPU ring with two lips seals it, two snap arms of the base hold it. A long-range receiver coil is
bonded under the lid; the transmitter coil lies in a housing hung under the garage roof by two M6
rods. Docked, the coils face each other and the receiver's 5 V reaches the board through a USB-C
male adapter: nothing touches, nothing is exposed.

World frame: x towards the front of the robot, y to the left, z up, in mm.
The LUBA 2 docks in REVERSE: the station tower is on the negative x side.
The robot, station and garage dimensions are approximate: measure them on site
and adjust the parameters marked "TO MEASURE". Design record: docs/ESP32_ENCLOSURE_REVIEW.md.

Modules: params.py (the parameters), layout.py (derived dimensions), enclosure.py, electronics.py,
coil_mount.py, coupling.py (coil coupling estimate), placement.py, assembly.py (parts and checks), checks.py, report.py,
viewer_data.py (texts of the viewer), mockups.py (robot, station), geometry.py (primitives).

Usage: python3 -I generate.py   (from any directory)
"""
from __future__ import annotations

import base64
import json
import sys
from pathlib import Path

import trimesh

ROOT = Path(__file__).resolve().parent.parent
# The sibling modules: python3 -I leaves the script directory out of sys.path.
sys.path.insert(0, str(Path(__file__).resolve().parent))

import viewer_data  # noqa: E402
from assembly import build_parts, check_fit, run_checks  # noqa: E402
from enclosure import sole_span  # noqa: E402
from geometry import M, cyl, ext, hexprism, rr, to_trimesh  # noqa: E402
from layout import *  # noqa: E402,F403
from params import *  # noqa: E402,F403
from placement import Placement, place  # noqa: E402
from report import report  # noqa: E402

COLORS = {
    "wheels": "#202224", "chassis": "#55595e", "shell": "#e4e6e8", "bumper": "#26282b",
    "camera": "#2b2f33", "camera_lens": "#2d6cdf", "rain_sensor": "#18a0c8", "buttons": "#3a3d40",
    "stop_button": "#d62828", "plate": "#4a4d50", "tower": "#5d6165", "roof": "#8a9096",
    "vhb": "#2b2b2b", "sole": "#c96f1c", "base": "#f08a24", "lid": "#f6a552", "seal_ring": "#2a7ab8", "vent": "#f2f2f2",
    "holder": "#151515", "battery": "#16a085", "bat_wire": "#c0392b", "bat_jst": "#f2f2f2",
    "antenna": "#e0a526", "ant_cable": "#2a2a2a", "pcb": "#101010", "esp_module": "#c7ccd1", "usb_c": "#b0b5ba",
    "adapter": "#1d5f2a", "tvs": "#141414", "wire_pos": "#d62828", "wire_neg": "#1b1b1b",
    "rx_coil": "#c8762e", "rx_ferrite": "#3a3a3a", "rx_board": "#1d5f2a",
    "house_body": "#2f6fd6", "house_cap": "#6f9de8", "tx_coil": "#c8762e", "tx_ferrite": "#3a3a3a", "tx_board": "#1d5f2a",
    "gland": "#1a1a1a", "cable": "#111111", "cable_in": "#8b2a2a", "bracket": "#3aa655", "rod": "#a9b0b7", "nut": "#cfd5db",
}
METAL = ("rod", "nut", "esp_module", "usb_c", "rx_coil", "tx_coil")


def export_stl(m: M, name: str, flip: bool = False) -> trimesh.Trimesh:
    if flip:
        m = m.rotate((180, 0, 0))
    bb = m.bounding_box()
    m = m.translate((-(bb[0] + bb[3]) / 2, -(bb[1] + bb[4]) / 2, -bb[2]))
    tm = to_trimesh(m)
    assert tm.is_watertight, name
    tm.export(ROOT / "stl" / name)
    return tm


def export_stls(p: dict) -> dict[str, trimesh.Trimesh]:
    stl_dir = ROOT / "stl"
    stl_dir.mkdir(exist_ok=True)
    for old in stl_dir.glob("*.stl"):
        old.unlink()
    stl = {
        "01_enclosure_base.stl": export_stl(p["base"], "01_enclosure_base.stl"),
        "02_enclosure_lid.stl": export_stl(p["lid"], "02_enclosure_lid.stl", flip=True),
        "03_coil_housing.stl": export_stl(p["house_body"], "03_coil_housing.stl"),
        "04_housing_cap.stl": export_stl(p["house_cap"], "04_housing_cap.stl", flip=True),
        "05_roof_bridge.stl": export_stl(p["bracket"], "05_roof_bridge.stl", flip=True),
    }
    if p["sole"] is not None:
        stl["06_deck_shim.stl"] = export_stl(p["sole"], "06_deck_shim.stl", flip=True)
    stl["07_seal_ring_tpu.stl"] = export_stl(p["ring_free"], "07_seal_ring_tpu.stl")
    return stl


class Scene:
    """GLB scene; node names carry group__part__exploded-view offset__index for the viewer."""

    def __init__(self) -> None:
        self.scene = trimesh.Scene()

    def add(self, m: M, group: str, key: str, explode: float = 0.0) -> None:
        tm = to_trimesh(m)
        hexc = COLORS[key]
        rgba = [int(hexc[i:i + 2], 16) / 255 for i in (1, 3, 5)] + [1.0]
        tm.visual = trimesh.visual.TextureVisuals(material=trimesh.visual.material.PBRMaterial(
            baseColorFactor=rgba, metallicFactor=0.6 if key in METAL else 0.05, roughnessFactor=0.55, alphaMode="OPAQUE"))
        k = 1
        while (name := f"{group}__{key}__{round(explode)}__{k}") in self.scene.geometry:
            k += 1
        self.scene.add_geometry(tm, node_name=name, geom_name=name)


def add_enclosure(s: Scene, p: dict, pl: Placement) -> None:
    exp = viewer_data.EXPLODE
    at_box = (pl.box_x, BOX_Y, pl.box_z)
    vhb_fp = rr(BODY_X - 2, BODY_Y - 2, R_BODY - 1)
    if p["sole"] is not None:
        s.add(p["sole"].translate((pl.box_x, BOX_Y, pl.sole_top)), "robot", "sole", exp["sole"])
        s.add(ext(vhb_fp, -VHB_T, 0).translate((pl.box_x, BOX_Y, pl.sole_top)), "robot", "vhb", exp["sole"] + exp["vhb"] / 2)
        s.add(ext(vhb_fp, -VHB_T, 0).translate(at_box), "robot", "vhb", exp["vhb"] / 2)
    else:
        s.add(ext(vhb_fp, -VHB_T, 0).translate(at_box), "robot", "vhb", exp["vhb"])
    s.add(p["base"].translate(at_box), "robot", "base")
    s.add(p["lid"].translate((pl.box_x, BOX_Y, pl.box_z + BASE_H)), "robot", "lid", exp["lid"])
    s.add(p["seal_ring"].translate(at_box), "robot", "seal_ring", exp["seal_ring"])
    s.add(p["vent"].translate(at_box), "robot", "vent", exp["vent"])
    for k, m in list(p["board"].items()) + list(p["receiver"].items()):
        s.add(m.translate(at_box), "robot", k, exp[k])


def add_mount(s: Scene, p: dict, pl: Placement) -> None:
    at_house = (pl.house_x, pl.house_y, pl.house_z)
    s.add(p["bracket"].translate((pl.house_x, pl.house_y, ROOF_Z)), "tx", "bracket", explode=60)
    s.add(p["house_body"].translate(at_house), "tx", "house_body")
    s.add(p["house_cap"].translate((pl.house_x, pl.house_y, pl.house_z + HOUSE_H)), "tx", "house_cap", explode=50)
    for k, m in list(p["tx"].items()) + list(p["gland"].items()):
        s.add(m.translate(at_house), "tx", k)
    for y in (-ROD_Y, ROD_Y):
        wx, wy = pl.house_x, pl.house_y + y
        s.add(cyl(3.0, pl.rod_bottom, pl.rod_top, wx, wy, 24), "tx", "rod")
        s.add(hexprism(10, pl.house_z + HOUSE_H - 5.2, pl.house_z + HOUSE_H, wx, wy), "tx", "nut")    # captive nut
        s.add(hexprism(10, pl.cap_top, pl.clamp_top, wx, wy), "tx", "nut")                         # washer + nut clamping the cap
        s.add(hexprism(10, pl.low_nut_bottom, pl.boss_bottom, wx, wy), "tx", "nut")                # setting nut under the bridge
        s.add(hexprism(10, pl.bar_top, pl.bar_top + WASHER_M6_T + 2 * NUT_M6_H, wx, wy), "tx", "nut")  # lock nuts on top


def build_scene(p: dict, pl: Placement) -> bytes:
    s = Scene()
    for k, m in p["robot"].items():
        s.add(m, "robot", k)
    for k, m in p["station"].items():
        s.add(m, "static", k)
    add_enclosure(s, p, pl)
    add_mount(s, p, pl)
    return s.scene.export(file_type="glb")


def write_viewer(glb: bytes, pl: Placement, v: dict[str, float], lines: dict[str, str], has_sole: bool) -> int:
    cards = viewer_data.enclosure_cards(v, has_sole) | viewer_data.electronics_cards(v) | viewer_data.mount_cards(pl)
    template = (ROOT / "cad" / "viewer_template.html").read_text(encoding="utf-8")
    html = (template.replace("__GLB_BASE64__", base64.b64encode(glb).decode("ascii"))
            .replace("__META_JSON__", json.dumps(viewer_data.metadata(pl, v)))
            .replace("__REPORT_JSON__", json.dumps(lines, ensure_ascii=False))
            .replace("__PARTS_JSON__", json.dumps(cards, ensure_ascii=False))
            .replace("__ANNOTS_JSON__", json.dumps(viewer_data.annotations(pl, v, has_sole), ensure_ascii=False))
            .replace("__DETAILS_JSON__", json.dumps(viewer_data.details(v, has_sole), ensure_ascii=False)))
    (ROOT / "viewer").mkdir(exist_ok=True)
    (ROOT / "viewer" / "luba-esp32-dock.html").write_text(html, encoding="utf-8")
    return len(html)


def main() -> int:
    check_fit()
    p = build_parts()
    has_sole = p["sole"] is not None
    deck_dmin, deck_dmax = sole_span()
    pl = place(deck_dmin, has_sole)
    errors, v = run_checks(p, pl)
    deck = (f"printed shim {SOLE_MIN:.1f}–{SOLE_MIN + deck_dmax - deck_dmin:.1f} mm (crowned deck R {DECK_R:.0f} mm)"
            if has_sole else "flat deck (DECK_R = 0), bottom bonded directly")
    lines = report(pl, v, deck)
    print("Dimension report")
    for k, line in lines.items():
        print(f"  - {k}: {line}")
    print("STL")
    for name, tm in export_stls(p).items():
        e = tm.extents
        print(f"  - {name}: {e[0]:.1f} × {e[1]:.1f} × {e[2]:.1f} mm, {tm.volume / 1000:.1f} cm³")
    size = write_viewer(build_scene(p, pl), pl, v, lines, has_sole)
    print(f"Scene: viewer/luba-esp32-dock.html ({size / 1e6:.1f} MB)")
    if errors:
        print("ERRORS:")
        for e in errors:
            print(f"  ✗ {e}")
        return 1
    print("Checks: OK")
    return 0


if __name__ == "__main__":
    sys.exit(main())
