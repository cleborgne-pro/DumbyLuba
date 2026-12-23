"""Dimension report printed by the generator and shown in the viewer's Dimensions tab."""
from __future__ import annotations

from coil_mount import HOUSE_OUT
from layout import *  # noqa: F403 (derived dimensions)
from params import *  # noqa: F403 (parameters shared by every part)
from placement import Placement
from viewer_data import dims, fmt


def report(pl: Placement, v: dict[str, float], deck: str) -> dict[str, str]:
    """Report lines, from the placement and the values computed by the checks."""
    return {
        "Enclosure, overall size": f"{dims(LID_X, LID_Y, BASE_H + LID_T)} (x × y × h), VHB-bonded; body {dims(BODY_X, BODY_Y)}",
        "Inner volume": dims(IN_X, IN_Y, IN_H),
        "Closure": f"cap lid without screws: {fmt(SKIRT_H)} mm skirt around a {fmt(SPIGOT_T)} mm spigot, 2 snap arms (ends), ePTFE vent",
        "TPU ring": f"2 lips {fmt(RING_LIP_T)} × {fmt(RING_LIP_L)} mm; interference {fmt(v['e_in'], 2)} (spigot) / {fmt(v['e_out'], 2)} mm (skirt), "
                    f"±{RING_TOL} mm of print tolerance; {fmt(v['f_in'], 3)} / {fmt(v['f_out'], 3)} N/mm; strain ≤ {v['lip_strain']:.1%}",
        "Lid push-on force": f"≈ {fmt(v['push_greased'], 0)} N with silicone grease, up to {fmt(v['push_dry_max'], 0)} N dry and stiff TPU",
        "Snap arms": f"{dims(ARM_W, ARM_T)}, {fmt(ARM_L)} mm free, catch {fmt(ARM_ENGAGE)} mm, strain {v['arm_strain']:.2%}, "
                     f"≈ {fmt(v['arm_push'], 0)} N to press a nose through its window",
        "Coils": f"Ø{fmt(COIL_ID, 0)}/{fmt(COIL_OD, 0)} × {fmt(COIL_T)} mm, {fmt(COIL_GAP_NOM)} mm apart docked "
                 f"({fmt(AIR_NOM)} mm of air between lid and housing, stack {fmt(COIL_STACK)} mm)",
        "Current (estimate)": f"{fmt(v['i_nom'], 2)} A centered, {fmt(v['i_worst'], 2)} A at {fmt(v['rho'], 0)} mm of offset "
                              f"(±{DOCK_DX:.0f} along, ±{DOCK_DY:.0f} across); {I_NEED} A needed",
        "Height window": f"+{fmt(v['win_up'])} / −{fmt(v['win_down'])} mm = {fmt(v['win_up'] + v['win_down'])} mm "
                         f"(vendor minimum {COIL_GAP_MIN:.0f} mm, {I_NEED} A at the worst offset up to {fmt(v['g_max'])} mm)",
        "Offset accepted at the nominal height": f"up to {fmt(v['off_max'], 0)} mm off center",
        "Deck fit": deck,
        "Enclosure center (robot frame)": f"x = {pl.box_x:.0f} mm, y = {BOX_Y:.0f} mm",
        "Top of the lid": f"{fmt(pl.lid_top)} mm above the ground (camera: {CAM_TOP:.0f} mm)",
        "Minimum gap while backing in": f"{fmt(v['sweep_gap'])} mm with the robot {fmt(v['win_up'])} mm high (the lid passes under the housing)",
        "Coil housing": f"{dims(HOUSE_OUT, 2 * ROD_Y + LUG, HOUSE_H)} + {fmt(HOUSE_CAP_T, 0)} mm cap, {fmt(v['gap_cam'])} mm from the camera, "
                        f"captive nuts {fmt(v['nut_gap'])} mm outside the coil",
        "Housing adjustment travel": f"+{pl.adjust_up():.0f} / −{pl.adjust_down():.0f} mm",
        "Required clearance lid → roof": f"≥ {fmt(v['h_needed'])} mm (model: {fmt(ROOF_Z - pl.lid_top)} mm)",
        "M6 stainless threaded rods": f"2 × {pl.rod_len} mm",
        "Enclosure / camera, rain sensor": f"{fmt(v['gap_box_cam'])} mm / {fmt(v['gap_box_rain'])} mm",
        "Board": f"Olimex ESP32-S3-DevKit-Lipo {BOARD_W:.2f} × {BOARD_L:.2f} mm in the cradle, PCB top {fmt(PCB_Z1)} mm above the bottom; "
                 f"cradle snap arms strain {v['snap_strain']:.2%}",
        "18650 holder": f"{dims(HOLDER_L, HOLDER_W, HOLDER_H)} on a {fmt(HZ0 - FLOOR)} mm plinth, {fmt(v['cell_under_ferrite'])} mm under the ferrite",
        "Receiver board": f"{dims(*RX_BOARD)} under the ferrite; leads {OUT_WIRE_L:.0f} mm to the USB-C adapter (route {fmt(v['wire_len'], 0)} mm)",
        "Flashing access (lid open)": f"{USB_PLUG_L:.0f} mm of straight plug in front of the free USB-C socket",
        "FPC antenna (−y end wall)": f"{dims(ANT_L, ANT_W)}, {fmt(v['gap_ant_coil'])} mm from the receiver coil, {fmt(v['gap_ant_cell'])} mm from the cell",
        "u.FL cable route": f"{v['ant_route']:.0f} mm without the slack loop (cable {ANT_CABLE[0]:.0f}–{ANT_CABLE[1]:.0f} mm)",
    }
