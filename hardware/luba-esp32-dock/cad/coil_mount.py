"""Coil mount under the garage roof: transmitter housing and cap, transmitter coil stack, cable gland, roof bridge.

Housing frame: origin at the center of the housing underside (its lowest rigid point), x towards
the front of the robot, z up. The transmitter coil lies on the floor, centered on the origin; the
housing hangs from the roof bridge by two M6 rods at y = ±ROD_Y, outside the coil.
"""
from __future__ import annotations

from geometry import *  # noqa: F403 (primitives shared by every part)
from layout import *  # noqa: F403 (derived dimensions)
from params import *  # noqa: F403 (parameters shared by every part)

HOUSE_OUT = HOUSE_IN + 2 * HOUSE_WALL
NUT_POCKET, ROD_HOLE_DEPTH = 10.2, 14.0          # captive M6 nut (10 across flats), blind hole for the rod
TXB_X = HOUSE_IN / 2 - TX_BOARD[0] / 2 - 2.0      # transmitter board on the +x side, away from the gland


def housing_footprint() -> CS:
    """Square housing with rounded corners and a lug around each rod."""
    lugs = rr(LUG, 2 * ROD_Y + LUG, LUG / 2 - 0.01)
    return rr(HOUSE_OUT, HOUSE_OUT, HOUSE_R + HOUSE_WALL) + lugs


def make_housing_body() -> M:
    """Housing printed floor down: cavity for the coil and the board, captive M6 nuts in the lugs,
    weep hole, 45° lead-in on the lower +x edge (a lid arriving too high slides under it)."""
    h, hx = HOUSE_H, HOUSE_OUT / 2
    lead = profile_xz([(-hx, 0), (hx - HOUSE_LEAD, 0), (hx, HOUSE_LEAD), (hx, h), (-hx, h)], 2 * ROD_Y + LUG + 2)
    body = ext(housing_footprint(), 0, h) ^ lead
    cuts = [ext(rr(HOUSE_IN, HOUSE_IN, HOUSE_R), HOUSE_FLOOR, h + 1), cyl(1.5, -1, HOUSE_FLOOR + 1, -HOUSE_IN / 2 + 6, 0.0, 24)]
    for y in (-ROD_Y, ROD_Y):
        cuts.append(hexprism(NUT_POCKET, h - 5.5, h + 1, 0, y))
        cuts.append(cyl(3.2, h - ROD_HOLE_DEPTH, h + 1, 0, y, 32))
    return check(body - union(*cuts), "housing body")


def make_housing_cap() -> M:
    """Cap in assembled position (z = 0 on the body), clamped by the rod nuts; tongue into the cavity, PG7 hole."""
    cap = ext(housing_footprint(), 0, HOUSE_CAP_T)
    tongue = ext(rr(HOUSE_IN - 0.8, HOUSE_IN - 0.8, HOUSE_R - 0.4), -2, 0.01)
    cuts = [cyl(3.3, -3, HOUSE_CAP_T + 1, 0, y, 32) for y in (-ROD_Y, ROD_Y)]
    cuts.append(ext(rr(HOUSE_IN - 6, HOUSE_IN - 6, HOUSE_R - 3), -3, -0.01))
    cuts.append(cyl(PG7_D / 2, -3, HOUSE_CAP_T + 1, PG7_X, 0.0, 48))
    return check(union(cap, tongue) - union(*cuts), "housing cap")


def make_tx_parts() -> dict[str, M]:
    """Transmitter coil on the floor, ferrite sheet over it, board on foam tape (housing frame)."""
    r0, r1 = COIL_ID / 2, COIL_OD / 2
    board = box(TXB_X - TX_BOARD[0] / 2, TXB_X + TX_BOARD[0] / 2, -TX_BOARD[1] / 2, TX_BOARD[1] / 2,
                TXB_Z0, TXB_Z0 + TX_BOARD[2])
    return {
        "tx_coil": cyl(r1, TX_COIL_Z0, TX_COIL_Z1) - cyl(r0, TX_COIL_Z0 - 1, TX_COIL_Z1 + 1),
        "tx_ferrite": cyl(r1, TX_COIL_Z1, TX_FERRITE_Z1),
        "tx_board": board,
    }


def make_gland() -> dict[str, M]:
    """PG7 gland in the cap, 24 V cable rising to the roof, wires down to the board terminals (housing frame)."""
    top = HOUSE_H + HOUSE_CAP_T
    z_run = HOUSE_H - 4.0
    x_end = TXB_X - TX_BOARD[0] / 2 + 2.0
    wires = [tube([(PG7_X, dy, top - 1.0), (PG7_X, dy, z_run), (x_end, dy, z_run), (x_end, dy, TXB_Z0 + TX_BOARD[2] - 1.0)], 0.9)
             for dy in (-2.0, 2.0)]
    return {
        "gland": union(cyl(8.5, top, top + 4, PG7_X, 0.0, 6), cyl(6.0, top + 4, top + 12, PG7_X, 0.0, 32),
                       cyl(8.5, HOUSE_H - 5.0, HOUSE_H - 0.01, PG7_X, 0.0, 6)),
        "cable": tube([(PG7_X, 0.0, top + 2), (PG7_X, 0.0, top + 30), (PG7_X - 60, 0.0, top + 40)], 3.0),
        "cable_in": union(*wires),
    }


def make_bracket() -> M:
    """Bridge under the roof: z = 0 at the roof, part pointing down (negative z). Rods at y = ±ROD_Y."""
    top = box(-BR_X / 2, BR_X / 2, -BR_Y / 2, BR_Y / 2, -BR_PLATE, 0)
    z_bar_top = -BR_PLATE - BR_GAP
    z_bar_bot = z_bar_top - BR_BAR
    walls = [box(-BR_X / 2, BR_X / 2, s * BR_Y / 2 - (4 if s > 0 else 0), s * BR_Y / 2 + (0 if s > 0 else 4),
                 z_bar_bot, -BR_PLATE + 0.01) for s in (-1, 1)]
    bar = box(-BR_X / 2, BR_X / 2, -BR_Y / 2, BR_Y / 2, z_bar_bot, z_bar_top)
    bosses = [cyl(8.0, z_bar_bot - BR_BOSS, z_bar_bot + 0.01, x, 0) for x in (-ROD_Y, ROD_Y)]
    holes = [cyl(3.4, z_bar_bot - BR_BOSS - 1, z_bar_top + 1, x, 0, 32) for x in (-ROD_Y, ROD_Y)]
    # cut-outs in the bonding plate (leaves 2 wide strips for the VHB)
    holes.append(box(-25, 25, -10, 10, -BR_PLATE - 1, 1))
    # drawn along x then rotated: the crossbar and the rods are aligned on y
    return check((union(top, *walls, bar, *bosses) - union(*holes)).rotate((0, 0, 90)), "bracket")
