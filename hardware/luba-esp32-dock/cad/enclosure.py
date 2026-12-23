"""Printed enclosure: base with its board cradle and snap arms, cap lid with its skirt, TPU seal ring, deck shim and vent.

Screwless closure: the lid is a cap whose skirt surrounds a spigot at the top of the base walls. A
TPU ring with two lips sits on a ledge of the spigot; its inner lip presses the spigot and its outer
lip the inside of the skirt, so the seal needs no clamping force. Two snap arms of the base (±y
ends) hook into windows of the skirt; press their noses through the windows to lift the lid.
"""
from __future__ import annotations

import math

from geometry import *  # noqa: F403 (primitives shared by every part)
from layout import *  # noqa: F403 (derived dimensions)
from params import *  # noqa: F403 (parameters shared by every part)


def make_cradle() -> list[M]:
    """Board cradle and holder plinth, printed with the base (no supports: no overhang > 0.6 mm).

    The PCB has no mounting holes: it rests on the ledges of 4 corner pillars, is located by their
    side walls and by two end stops on the module side, and is held down by one snap arm per long
    side. The USB end stays open for the plugs.
    """
    parts = []
    for side in (-1, 1):
        edge = BX0 if side < 0 else BX1
        wall_in = edge + side * CRADLE_GAP                  # inner face of the side walls
        wall_out = wall_in + side * POST_T
        ledge_in = edge - side * LEDGE
        xs = sorted((wall_out, ledge_in))
        xw = sorted((wall_out, wall_in))
        for (y0, y1) in ((BY0, BY0 + POST_LEN), (BY1 - POST_LEN, BY1)):
            parts.append(box(xs[0], xs[1], y0, y1, FLOOR - 0.01, PCB_Z0))
            parts.append(box(xw[0], xw[1], y0, y1, FLOOR - 0.01, PCB_Z1 + 0.6))
        # end stop on the module side, outside the module footprint, up to the top of the PCB
        parts.append(box(xs[0], xs[1], BY0 - CRADLE_GAP - POST_T, BY0 - CRADLE_GAP, FLOOR - 0.01, PCB_Z1))
        # snap arm: free from the floor up, hook chamfered on top (the board clips in from above)
        ys = BY1 - SNAP_Y
        xa = sorted((wall_in, wall_in + side * SNAP_T))
        parts.append(box(xa[0], xa[1], ys - SNAP_W / 2, ys + SNAP_W / 2, FLOOR - 0.01, PCB_Z1 + 0.1))
        zh = PCB_Z1 + 0.1
        hook = [(wall_in + side * SNAP_T, zh), (wall_in - side * SNAP_HOOK, zh), (wall_in, zh + 1.2),
                (wall_in + side * SNAP_T, zh + 1.2)]
        parts.append(prism_xz(hook, ys - SNAP_W / 2, ys + SNAP_W / 2))
    # plinth under the battery holder, with a low rim on the board side (the +x wall locates the other side)
    parts.append(box(HX0 - 1.6, HX1 + 0.6, HY0 - 0.4, HY1 + 0.4, FLOOR - 0.01, HZ0))
    parts.append(box(HX0 - 1.6, HX0 - 0.4, HY0 - 0.4, HY1 + 0.4, HZ0 - 0.01, HZ0 + 1.5))
    return parts


def outline(off: float) -> CS:
    """Outline of the base body grown outwards by off (mm)."""
    return rr(BODY_X + 2 * off, BODY_Y + 2 * off, R_BODY + off)


def taper(off0: float, z0: float, off1: float, z1: float) -> M:
    """Loft between two body outlines (convex, so the hull is the loft)."""
    return M.batch_hull([ext(outline(off0), z0, z0 + 0.01), ext(outline(off1), z1 - 0.01, z1)])


def sloped_wall(face0: float, face1: float, z0: float, z1: float, w: float) -> M:
    """Thin ring from z0 to z1 whose face moves from offset face0 to face1, w thick outwards (w < 0: inwards)."""
    lo0, hi0 = sorted((face0, face0 + w))
    lo1, hi1 = sorted((face1, face1 + w))
    k = (lo1 - lo0) / (z1 - z0)
    # the inner loft runs 1 mm past both ends along the same slope, so the cut leaves no skin
    return taper(hi0, z0, hi1, z1) - taper(lo0 - k, z0 - 1.0, lo1 + k, z1 + 1.0)


def arm_profile() -> list[tuple[float, float]]:
    """Snap arm in (d, z), d outwards from the body face: root block, arm, nose (45° below up to the skirt face)."""
    return [(-0.5, 0.0), (ARM_D1, 0.0), (ARM_D1, ARM_CATCH_Z - (SK_IN - ARM_D1)), (SK_IN, ARM_CATCH_Z),
            (NOSE_TIP, ARM_CATCH_Z), (NOSE_TIP, ARM_CATCH_Z + 0.5), (ARM_D1, NOSE_TOP_Z), (ARM_GAP, NOSE_TOP_Z),
            (ARM_GAP, ARM_ROOT_Z), (-0.5, ARM_ROOT_Z)]


def make_arms() -> M:
    """The two snap arms, on the flat of the ±y end walls (enclosure frame)."""
    arms = []
    for s in (-1, 1):
        pts = [(s * (BODY_Y / 2 + d), z) for d, z in arm_profile()]
        arms.append(prism_yz(pts, -ARM_W / 2, ARM_W / 2))
    return union(*arms)


def make_base() -> M:
    """Base: body, spigot with its ledge, snap arms, board cradle and holder plinth; vent hole in the rear wall."""
    body = ext(outline(0.0), 0, BASE_H)
    spigot = union(ext(outline(SPIGOT_T), LEDGE_Z - 0.01, BASE_H - SPIGOT_CH),
                   taper(SPIGOT_T, BASE_H - SPIGOT_CH, SPIGOT_T - SPIGOT_CH, BASE_H))
    ledge = union(ext(outline(LEDGE_OUT), LEDGE_Z0, LEDGE_Z),
                  taper(0.0, LEDGE_Z0 - LEDGE_OUT, LEDGE_OUT, LEDGE_Z0 + 0.01))    # 45° underneath
    solid = union(body, spigot, ledge, make_arms())
    cuts = union(ext(rr(IN_X, IN_Y, R_IN), FLOOR, BASE_H + 1),
                 cyl_x(VENT_R, -BODY_X / 2 - 1, -IN_X / 2 + 1, VENT_Y, VENT_Z, 32))
    return check(union(solid - cuts, *make_cradle()), "base")


def make_lid() -> M:
    """Cap lid in assembled position (z = 0 on the base rim), skirt pointing down.

    Flat plate with a locating recess for the receiver coil underneath, an engraved coil outline and
    forward arrow on top; skirt with a lead-in inside its bottom edge and a window for each snap arm.
    """
    plate = M.batch_hull([ext(outline(SK_OUT), 0, LID_T - LID_CH), ext(outline(SK_OUT - LID_CH), LID_T - 0.01, LID_T)])
    skirt = ext(outline(SK_OUT) - outline(SK_IN), -SKIRT_H, 0.01)
    lead_in = taper(SK_IN + SKIRT_CH, -SKIRT_H - 0.01, SK_IN, -SKIRT_H + SKIRT_CH)
    cuts = [lead_in, cyl(COIL_OD / 2 + 0.5, -0.01, COIL_RECESS, 0.0, RX_COIL_Y)]
    for s in (-1, 1):
        y0, y1 = sorted((s * (BODY_Y / 2 + SK_IN - 0.5), s * (BODY_Y / 2 + SK_OUT + 0.5)))
        cuts.append(box(-ARM_W / 2 - 0.6, ARM_W / 2 + 0.6, y0, y1, WIN_Z0 - BASE_H, WIN_Z1 - BASE_H))
    # engraved marks: coil outline (where the housing goes) and arrow pointing forward
    ring = (CS.circle(COIL_OD / 2, 128) - CS.circle(COIL_OD / 2 - 0.8, 128)).translate((0.0, RX_COIL_Y))
    arrow = CS([[(LID_X / 2 - 5, 0), (LID_X / 2 - 11, 5), (LID_X / 2 - 11, -5)]])
    cuts.append(ext(ring + arrow + glyph("+", 0.0, RX_COIL_Y), LID_T - 0.4, LID_T + 1))
    return check(union(plate, skirt) - union(*cuts), "lid")


def make_seal_ring(fitted: bool = True) -> M:
    """TPU ring (enclosure frame): heel on the ledge, inner lip on the spigot, outer lip on the skirt.

    fitted=False gives the free shape, as printed (heel on the bed, V opening up).
    """
    z0 = RING_Z_ROOT
    heel = ext(outline(RING_ROOT_OUT) - outline(RING_ROOT_IN), LEDGE_Z, z0 + 0.01)
    tip_in = SPIGOT_T if fitted else RING_ROOT_IN - LIP_IN_REACH
    tip_out = SK_IN if fitted else RING_ROOT_OUT + LIP_OUT_REACH
    lips = []
    for root, tip, sign in ((RING_ROOT_IN, tip_in, 1.0), (RING_ROOT_OUT, tip_out, -1.0)):
        reach = abs(tip - root)
        z_tip = z0 + math.sqrt(RING_LIP_L ** 2 - reach ** 2)
        w = RING_LIP_T / math.cos(math.asin(reach / RING_LIP_L))     # horizontal thickness of the inclined lip
        lips.append(sloped_wall(root, tip, z0, z_tip, sign * w))
    return check(union(heel, *lips), "seal ring")


def deck_drop(y_world: float) -> float:
    """Drop of the deck at the given y relative to its top (0 for a flat deck)."""
    if DECK_R <= 0:
        return 0.0
    d = abs(y_world - DECK_CROWN_Y)
    if d >= DECK_R:
        raise SystemExit("DECK_R smaller than half the enclosure width")
    return DECK_R - math.sqrt(DECK_R ** 2 - d ** 2)


def sole_span() -> tuple[float, float]:
    """Minimum and maximum drop of the deck under the enclosure footprint."""
    y0, y1 = BOX_Y - BODY_Y / 2, BOX_Y + BODY_Y / 2
    ys = [y0, y1] + ([DECK_CROWN_Y] if y0 < DECK_CROWN_Y < y1 else [])
    drops = [deck_drop(y) for y in ys]
    return min(drops), max(drops)


def make_sole() -> M | None:
    """Shim matching the deck crown (enclosure frame, flat top at z = 0, pointing down).

    Printed flat face on the bed (curved face up, no supports), VHB-bonded between the
    enclosure bottom and the deck. No shim if the deck is flat (DECK_R = 0).
    """
    if DECK_R <= 0:
        return None
    dmin, dmax = sole_span()
    t = SOLE_MIN + (dmax - dmin)
    slab = ext(rr(BODY_X - 2, BODY_Y - 2, R_BODY - 1), -t, 0)
    # x-axis cylinder standing for the deck: its surface passes SOLE_MIN below the highest point
    axis_y = DECK_CROWN_Y - BOX_Y
    axis_z = -SOLE_MIN + dmin - DECK_R
    deck = cyl_x(DECK_R, -BODY_X, BODY_X, axis_y, axis_z, 1440)
    return check(slab - deck, "sole")


def make_vent() -> M:
    """Adhesive ePTFE membrane over the vent hole of the rear wall (enclosure frame)."""
    return cyl_x(VENT_PATCH_R, -BODY_X / 2 - 0.4, -BODY_X / 2 - 0.01, VENT_Y, VENT_Z, 32)
