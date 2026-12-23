"""Assembly of the model and its blocking checks, without any output: used by generate.py, and by the copies of
this generator that rebuild the parts elsewhere (they need manifold3d and numpy only, no trimesh).
"""
from __future__ import annotations

import checks
from coil_mount import make_bracket, make_gland, make_housing_body, make_housing_cap, make_tx_parts
from electronics import make_board, make_receiver
from enclosure import make_base, make_lid, make_seal_ring, make_sole, make_vent
from geometry import M, union
from layout import *  # noqa: F403 (derived dimensions)
from mockups import make_robot, make_station
from params import *  # noqa: F403 (parameters shared by every part)
from placement import Placement


def check_fit() -> None:
    """Dimension errors that make the rest meaningless."""
    if HZ0 < FLOOR + 0.5 or HZ0 + HOLDER_H > RX_FERRITE_Z0:
        raise SystemExit(f"Battery holder {HOLDER_H:.0f} mm does not fit between the floor and the receiver ferrite")
    if PCB_Z0 - COMP_BOT < FLOOR + 0.5:
        raise SystemExit("Board components too tall for the inner height")
    if COIL_OD / 2 + 1 > IN_X / 2 or RX_COIL_Y + COIL_OD / 2 + 1 > IN_Y / 2:
        raise SystemExit("Receiver coil larger than the inside of the enclosure")
    if AIR_NOM < 2.0:
        raise SystemExit(f"Coil stack {COIL_STACK:.1f} mm leaves no air for a {COIL_GAP_NOM} mm coil distance")


def build_parts() -> dict:
    """Every part in its own frame: enclosure frame, lid frame (z = 0 on the base rim) or housing frame."""
    return {
        "base": make_base(), "lid": make_lid(), "seal_ring": make_seal_ring(), "ring_free": make_seal_ring(fitted=False),
        "sole": make_sole(), "vent": make_vent(), "board": make_board(), "receiver": make_receiver(),
        "house_body": make_housing_body(), "house_cap": make_housing_cap(), "tx": make_tx_parts(), "gland": make_gland(),
        "bracket": make_bracket(), "robot": make_robot(), "station": make_station(),
    }


def world_parts(p: dict, pl: Placement) -> dict[str, M]:
    """Enclosure and rigid mount in the world frame, robot docked."""
    at_box = (pl.box_x, BOX_Y, pl.box_z)
    at_house = (pl.house_x, pl.house_y, pl.house_z)
    rigid = union(p["house_body"], p["house_cap"].translate((0, 0, HOUSE_H)), p["gland"]["gland"], p["gland"]["cable"])
    return {"base": p["base"].translate(at_box), "lid": p["lid"].translate((pl.box_x, BOX_Y, pl.box_z + BASE_H)),
            "rigid": rigid.translate(at_house)}


def run_checks(p: dict, pl: Placement) -> tuple[list[str], dict[str, float]]:
    errors: list[str] = []
    lid_on = p["lid"].translate((0, 0, BASE_H))
    v = checks.closure_checks(p["base"], lid_on, p["seal_ring"], errors)
    v |= checks.interior_checks(p["base"], lid_on, p["board"], p["receiver"], errors)
    v |= checks.coupling_checks(errors)
    v |= checks.housing_checks(p["tx"], p["house_body"], errors)
    w = world_parts(p, pl)
    enclosure = union(w["base"], w["lid"])
    moving = union(*p["robot"].values(), enclosure).translate((0, 0, v["win_up"]))
    v["sweep_gap"], at = checks.sweep_gap(moving, w["rigid"])
    if v["sweep_gap"] < S_MIN - 0.05:
        errors.append(f"the robot, {v['win_up']:.1f} mm high, hits the coil housing while backing up: gap {v['sweep_gap']:.1f} mm at {at:.0f} mm")
    cam = p["robot"]["camera"]
    v["gap_cam"], v["gap_box_cam"] = w["rigid"].min_gap(cam, 100.0), enclosure.min_gap(cam, 100.0)
    v["gap_box_rain"] = enclosure.min_gap(p["robot"]["rain_sensor"], 100.0)
    if v["gap_box_cam"] < 5.0 or v["gap_cam"] < 5.0:
        errors.append(f"enclosure or housing too close to the camera: {v['gap_box_cam']:.1f} / {v['gap_cam']:.1f} mm")
    if pl.adjust_up() < ADJ_MIN or pl.adjust_down() < ADJ_MIN:
        errors.append(f"insufficient adjustment travel: +{pl.adjust_up():.1f} / −{pl.adjust_down():.1f} mm")
    v["h_needed"] = (AIR_NOM + HOUSE_H + HOUSE_CAP_T + 2 * (WASHER_M6_T + NUT_M6_H) + ADJ_MIN + BR_BOSS + BR_BAR + BR_GAP + BR_PLATE)
    if ROOF_Z - pl.lid_top < v["h_needed"]:
        errors.append(f"roof {ROOF_Z - pl.lid_top:.1f} mm above the lid: {v['h_needed']:.1f} mm needed")
    if pl.lid_top > CAM_TOP - 3.0:
        errors.append(f"lid top {pl.lid_top:.1f} mm: less than 3 mm under the camera top ({CAM_TOP:.0f} mm)")
    return errors, v
