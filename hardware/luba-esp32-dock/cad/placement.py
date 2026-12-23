"""World positions of the enclosure, the coil housing, the rods and their nuts, robot docked at its nominal height."""
from __future__ import annotations

import math
from dataclasses import dataclass

from layout import *  # noqa: F403 (derived dimensions)
from params import *  # noqa: F403 (parameters shared by every part)


@dataclass(frozen=True)
class Placement:
    box_x: float            # enclosure center (robot frame, docked)
    box_z: float            # underside of the enclosure
    sole_top: float | None  # top of the deck shim, if any
    lid_top: float
    house_x: float          # housing center, above the receiver coil
    house_y: float
    house_z: float          # underside of the housing (its lowest rigid point)
    cap_top: float
    clamp_top: float        # top of the nut clamping the cap
    bar_top: float          # roof bridge crossbar
    boss_bottom: float
    low_nut_bottom: float   # adjustment nut under the bridge
    rod_bottom: float
    rod_top: float
    rod_len: int

    def adjust_up(self) -> float:
        """How far the housing can still go up on its rods."""
        return self.low_nut_bottom - self.clamp_top

    def adjust_down(self) -> float:
        """How far it can still go down (top of the rods against the roof)."""
        return (ROOF_Z - BR_PLATE) - self.rod_top


def place(deck_dmin: float, has_sole: bool) -> Placement:
    """Placement for a deck whose highest point under the enclosure is deck_dmin below DECK_Z."""
    box_x = CAM_X0 - CAM_GAP - LID_X / 2
    deck_top = DECK_Z - deck_dmin
    sole_top = deck_top + VHB_T + SOLE_MIN if has_sole else None
    box_z = (sole_top if has_sole else deck_top) + VHB_T
    lid_top = box_z + BASE_H + LID_T
    house_z = lid_top + AIR_NOM
    cap_top = house_z + HOUSE_H + HOUSE_CAP_T
    clamp_top = cap_top + WASHER_M6_T + NUT_M6_H
    bar_top = ROOF_Z - BR_PLATE - BR_GAP
    boss_bottom = bar_top - BR_BAR - BR_BOSS
    low_nut_bottom = boss_bottom - WASHER_M6_T - NUT_M6_H
    rod_bottom = house_z + HOUSE_H - 13.0                  # 14 mm blind hole, 1 mm margin
    rod_top_min = bar_top + WASHER_M6_T + 2 * NUT_M6_H + ROD_TOP_MARGIN
    rod_len = math.ceil(rod_top_min - rod_bottom)
    return Placement(box_x, box_z, sole_top, lid_top, box_x, BOX_Y + RX_COIL_Y, house_z, cap_top, clamp_top,
                     bar_top, boss_bottom, low_nut_bottom, rod_bottom, rod_bottom + rod_len, rod_len)
