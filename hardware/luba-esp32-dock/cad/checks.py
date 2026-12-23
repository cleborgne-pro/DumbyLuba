"""Blocking checks of the model: each function appends its failures to `errors` and returns the values it computed.

Subjects: screwless closure (TPU ring, snap arms), receiver and electronics inside the enclosure,
coil coupling over the docking window, coil mount and clearances on the robot and under the roof.
"""
from __future__ import annotations

import math

import coupling
from coil_mount import HOUSE_OUT, NUT_POCKET, TXB_X
from electronics import antenna_cable_path, board_envelopes, output_wire_path
from enclosure import make_cradle
from geometry import *  # noqa: F403 (primitives shared by every part)
from layout import *  # noqa: F403 (derived dimensions)
from params import *  # noqa: F403 (parameters shared by every part)

TOUCH = 0.5                 # mm³: parts pressed together only touch


def lip_force(e: float, angle: float) -> float:
    """Radial force of a TPU lip (N per mm of ring) for an interference e, lip at `angle` degrees from vertical."""
    k = TPU_E * RING_LIP_T ** 3 / (4 * RING_LIP_L ** 3)        # cantilever stiffness per mm, across the lip
    return k * e * math.cos(math.radians(angle)) ** 2


def lip_strain(e: float, angle: float) -> float:
    """Bending strain at the lip root for an interference e."""
    return 3 * RING_LIP_T * e * math.cos(math.radians(angle)) / (2 * RING_LIP_L ** 2)


def lip_tip_z(reach: float) -> float:
    return RING_Z_ROOT + math.sqrt(RING_LIP_L ** 2 - reach ** 2)


def perimeter(off: float) -> float:
    """Length of the body outline grown by off."""
    return 2 * (BODY_X + BODY_Y + 4 * off) - (8 - 2 * math.pi) * (R_BODY + off)


def ring_checks(errors: list[str]) -> dict[str, float]:
    """Interference, strain and forces of the two lips, ledge and height of the ring."""
    lips = {"inner": (RING_E_IN, RING_LIP_IN), "outer": (RING_E_OUT, RING_LIP_OUT)}
    for name, (e, ang) in lips.items():
        if e - RING_TOL < 0.05:
            errors.append(f"{name} lip interference {e:.2f} mm: contact lost with −{RING_TOL} mm of print tolerance")
        if lip_strain(e + RING_TOL, ang) > RING_STRAIN_MAX:
            errors.append(f"{name} lip strain {lip_strain(e + RING_TOL, ang):.1%} above {RING_STRAIN_MAX:.0%} at +{RING_TOL} mm")
    if LEDGE_OUT - RING_ROOT_OUT < 0.1 or SK_IN - LEDGE_OUT < 0.3:
        errors.append(f"ledge {LEDGE_OUT - RING_ROOT_OUT:.2f} mm beyond the heel, {SK_IN - LEDGE_OUT:.2f} mm from the skirt (0.1 / 0.3 minimum)")
    tips = (lip_tip_z(RING_CLEAR), lip_tip_z(SK_IN - RING_ROOT_OUT), lip_tip_z(LIP_IN_REACH), lip_tip_z(LIP_OUT_REACH))
    if max(tips) > min(BASE_H - 0.5, BASE_H - SPIGOT_CH):
        errors.append(f"ring lips {max(tips):.1f} mm high: they reach the spigot chamfer or the lid")
    f_out = lip_force(RING_E_OUT, RING_LIP_OUT)
    length = perimeter(SK_IN)
    worst = lip_force(RING_E_OUT + RING_TOL, RING_LIP_OUT) * 1.3 * length    # +tolerance, +30 % on TPU_E
    return {"e_in": RING_E_IN, "e_out": RING_E_OUT, "f_in": lip_force(RING_E_IN, RING_LIP_IN), "f_out": f_out,
            "ring_len": length, "push_greased": MU_TPU[0] * f_out * length, "push_dry_max": MU_TPU[1] * worst,
            "lip_strain": max(lip_strain(e + RING_TOL, a) for e, a in lips.values())}


def arm_checks(errors: list[str]) -> dict[str, float]:
    """Snap arms: strain and room to pass the skirt, engagement, place under the ledge."""
    defl = ARM_ENGAGE + 0.1
    length = ARM_L + NOSE_H / 2
    strain = 3 * ARM_T * defl / (2 * length ** 2)
    inertia = ARM_W * ARM_T ** 3 / 12
    if strain > ARM_STRAIN_MAX:
        errors.append(f"snap arm strain {strain:.2%} above {ARM_STRAIN_MAX:.0%}")
    if defl > ARM_GAP - 0.2:
        errors.append(f"snap arm needs {defl:.1f} mm to pass the skirt, only {ARM_GAP - 0.2:.1f} mm of room behind it")
    if SK_IN - ARM_D1 < 0.5:
        errors.append(f"snap arm {SK_IN - ARM_D1:.2f} mm from the skirt (minimum 0.5)")
    if NOSE_TOP_Z > LEDGE_Z0 - LEDGE_OUT - 0.3:
        errors.append("snap arm nose under the ledge chamfer")
    if SKIRT_Z0 < VENT_Z + VENT_PATCH_R + 0.2:
        errors.append("lid skirt in front of the vent membrane")
    return {"arm_strain": strain, "arm_push": 3 * E_ASA * inertia * defl / length ** 3, "arm_defl": defl}


def closure_checks(base: M, lid_on: M, ring: M, errors: list[str]) -> dict[str, float]:
    """Screwless closure: ring, arms and the three parts against each other."""
    values = ring_checks(errors) | arm_checks(errors)
    for a, b, ma, mb in (("lid", "base", lid_on, base), ("seal ring", "base", ring, base), ("seal ring", "lid", ring, lid_on)):
        v = (ma ^ mb).volume()
        if v > TOUCH:
            errors.append(f"{a} colliding with the {b}: {v:.1f} mm³")
    probe = cyl_x(VENT_R - 0.2, -BODY_X / 2 - 6, -BODY_X / 2 + 0.5, VENT_Y, VENT_Z, 24)
    if (probe ^ union(base, lid_on)).volume() > 0.1:
        errors.append("the vent hole is blocked")
    return values


def electronics_groups(board: dict[str, M], receiver: dict[str, M], envelopes: dict[str, M]) -> dict[str, M]:
    return {
        "board": union(board["pcb"], board["esp_module"], board["usb_c"], board["bat_jst"],
                       *[v for k, v in envelopes.items() if k != "flashing USB-C plug"]),
        "holder": union(board["holder"], board["battery"]),
        "battery leads": board["bat_wire"], "antenna": board["antenna"], "antenna cable": board["ant_cable"],
        "USB-C adapter": board["adapter"], "TVS": board["tvs"],
        "receiver": union(receiver["rx_coil"], receiver["rx_ferrite"], receiver["rx_board"]),
        "receiver leads": union(receiver["wire_pos"], receiver["wire_neg"]),
        "flashing USB-C plug": envelopes["flashing USB-C plug"],
    }


PLUGGED = {("board", "battery leads"), ("holder", "battery leads"), ("board", "antenna cable"), ("antenna", "antenna cable"),
           ("board", "USB-C adapter"), ("USB-C adapter", "TVS"), ("USB-C adapter", "receiver leads"),
           ("TVS", "receiver leads"), ("receiver", "receiver leads")}


def interior_checks(base: M, lid_on: M, board: dict[str, M], receiver: dict[str, M], errors: list[str]) -> dict[str, float]:
    """Electronics and receiver against the enclosure and each other; antenna, cell and vent distances."""
    envelopes = board_envelopes()
    for name, part in list(board.items()) + list(envelopes.items()) + list(receiver.items()):
        for other, solid in (("base", base), ("lid", lid_on)):
            v = (part ^ solid).volume()
            if v > 0.05:
                errors.append(f"{name} colliding with the {other}: {v:.2f} mm³")
    groups = electronics_groups(board, receiver, envelopes)
    names = list(groups)
    for i, a in enumerate(names):
        for b in names[i + 1:]:
            if (a, b) not in PLUGGED and (v := (groups[a] ^ groups[b]).volume()) > 0.05:
                errors.append(f"{a} colliding with {b}: {v:.2f} mm³")
    coil = union(receiver["rx_coil"], receiver["rx_ferrite"])
    ant = board["antenna"]
    values = {"gap_ant_coil": ant.min_gap(coil, 100.0), "gap_ant_cell": ant.min_gap(board["battery"], 100.0),
              "gap_coil_wall": coil.min_gap(base, 20.0), "cell_under_ferrite": RX_FERRITE_Z0 - (HZ0 + HOLDER_H),
              "wire_len": max(path_length(output_wire_path(i)) for i in range(2))}
    if values["gap_ant_coil"] < ANT_COIL_MIN or values["gap_ant_cell"] < ANT_CLEAR_MIN:
        errors.append(f"antenna too close: {values['gap_ant_coil']:.1f} mm from the receiver coil (minimum {ANT_COIL_MIN:.0f}), "
                      f"{values['gap_ant_cell']:.1f} mm from the cell (minimum {ANT_CLEAR_MIN:.0f})")
    if values["gap_coil_wall"] < 0.5:
        errors.append(f"receiver coil {values['gap_coil_wall']:.1f} mm from the walls (minimum 0.5)")
    if values["cell_under_ferrite"] < CELL_FERRITE_MIN:
        errors.append(f"battery holder {values['cell_under_ferrite']:.1f} mm under the ferrite (minimum {CELL_FERRITE_MIN})")
    if ANT_L > IN_X - 2 * R_IN - 1:
        errors.append(f"antenna {ANT_L:.0f} mm longer than the flat part of the end wall ({IN_X - 2 * R_IN:.0f} mm)")
    path = antenna_cable_path()
    values["ant_route"] = path_length(path[:3]) + math.dist(path[2], path[-3]) + path_length(path[-3:])
    if values["ant_route"] > ANT_CABLE[0] - 10:
        errors.append(f"u.FL route {values['ant_route']:.0f} mm: too long for a {ANT_CABLE[0]:.0f} mm antenna cable")
    vent_room = cyl_x(VENT_R + 1.0, -IN_X / 2 - 0.5, -IN_X / 2 + 3.0, VENT_Y, VENT_Z, 24)
    if (vent_room ^ union(*groups.values(), *make_cradle())).volume() > 0.01:
        errors.append("the inner opening of the vent is obstructed")
    arm_l = PCB_Z1 + 0.1 - FLOOR
    values["snap_strain"] = 3 * SNAP_T * SNAP_HOOK / (2 * arm_l ** 2)
    if values["snap_strain"] > SNAP_STRAIN_MAX:
        errors.append(f"board snap arm strain {values['snap_strain']:.1%} above {SNAP_STRAIN_MAX:.0%}")
    return values


def coupling_checks(errors: list[str]) -> dict[str, float]:
    """Height window of the coil pair at the worst corner of the docking scatter."""
    rho = math.hypot(DOCK_DX, DOCK_DY)
    g_max = coupling.max_distance(rho, I_NEED, COIL_GAP_NOM)
    values = {"rho": rho, "win_up": COIL_GAP_NOM - COIL_GAP_MIN, "win_down": g_max - COIL_GAP_NOM, "g_max": g_max,
              "i_nom": coupling.current(COIL_GAP_NOM, 0.0), "i_worst": coupling.current(COIL_GAP_NOM, rho),
              "off_max": coupling.max_offset(COIL_GAP_NOM, I_NEED), "air_top": AIR_NOM - (COIL_GAP_NOM - COIL_GAP_MIN)}
    if values["i_worst"] < I_NEED:
        errors.append(f"{values['i_worst']:.2f} A at the nominal distance with {rho:.0f} mm of offset, {I_NEED} A needed")
    if values["win_up"] < WINDOW_MIN or values["win_down"] < WINDOW_MIN:
        errors.append(f"height window +{values['win_up']:.1f} / −{values['win_down']:.1f} mm, less than {WINDOW_MIN:.0f} mm on one side")
    if values["air_top"] < S_MIN:
        errors.append(f"housing {values['air_top']:.1f} mm above the lid at the top of the window (minimum {S_MIN})")
    return values


def housing_checks(tx: dict[str, M], body: M, errors: list[str]) -> dict[str, float]:
    """Transmitter parts inside the housing, metal kept away from the coil."""
    nut_gap = ROD_Y - NUT_POCKET / math.sqrt(3) - COIL_OD / 2
    if nut_gap < METAL_COIL_MIN:
        errors.append(f"captive M6 nuts {nut_gap:.1f} mm from the transmitter coil (minimum {METAL_COIL_MIN:.0f})")
    for name, part in tx.items():
        v = (part ^ body).volume()
        if v > 0.05:
            errors.append(f"{name} colliding with the housing: {v:.2f} mm³")
    if TXB_Z0 + TX_BOARD[2] > HOUSE_H - 2.5 or TXB_X + TX_BOARD[0] / 2 > HOUSE_IN / 2 - 0.5:
        errors.append("transmitter board does not fit under the cap tongue")
    return {"nut_gap": nut_gap, "house_out": HOUSE_OUT}


def sweep_gap(moving: M, rigid: M) -> tuple[float, float]:
    """Smallest gap between the robot backing in from +x and the rigid mount, and where it occurs."""
    best, at = 1e9, 0.0
    for d in range(0, 905, 5):
        g = moving.translate((float(d), 0, 0)).min_gap(rigid, 60.0)
        if g < best:
            best, at = g, float(d)
    return best, at
