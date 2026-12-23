"""Electronics in the enclosure: board, battery holder, antenna, receiver under the lid, adapter, wires, check envelopes."""
from __future__ import annotations

import math

from geometry import *  # noqa: F403 (primitives shared by every part)
from layout import *  # noqa: F403 (derived dimensions)
from params import *  # noqa: F403 (parameters shared by every part)


def antenna_cable_path() -> list[tuple[float, float, float]]:
    """u.FL cable: from the module over its end, down to the floor, one slack loop, up to the antenna feed."""
    ux = BXC + UFL_X
    zc = FLOOR + 0.7
    p2 = (ux, BY0 - 6.0, zc)
    loop_r, loop_c = 9.0, (ux, BY0 - 15.0)
    loop = [(loop_c[0] + loop_r * math.sin(2 * math.pi * k / 24), loop_c[1] + loop_r * math.cos(2 * math.pi * k / 24), zc)
            for k in range(1, 24)]
    return ([(ux, BY0 + 2.5, MOD_Z1 + 1.4), (ux, BY0 - 2.5, MOD_Z1 + 1.4), p2] + loop + [p2,
            (ANT_FEED[0], -IN_Y / 2 + 6.0, zc), (ANT_FEED[0], -IN_Y / 2 + 2.0, ANT_FEED[2]), ANT_FEED])


def battery_wire_path() -> list[tuple[float, float, float]]:
    """Holder leads: from the -y end of the holder, around the receiver board, above the corner pillars, to the JST socket."""
    zw, xw, yw = PCB_Z1 + 2.2, BX1 + 3.0, HY0 - 3.0
    return [(HXC, HY0 + 0.5, HZ0 + 10.0), (HXC, yw, HZ0 + 10.0), (HXC, yw, zw), (xw, yw, zw), (xw, JST_Y, zw),
            (BX1 + 1.7, JST_Y, zw)]


def output_wire_path(i: int) -> list[tuple[float, float, float]]:
    """Receiver output lead i (0: + red, 1: − black) from the +y end of the receiver board to its terminal on the adapter.

    Runs above the adapter and under the ferrite, then down onto the terminal. The slack that lets
    the lid lie beside the base (OUT_WIRE_L) is coiled there and not drawn.
    """
    dx = -3.0 if i == 0 else 3.0
    y_end = RXB_Y + RX_BOARD[1] / 2
    z_run = RX_FERRITE_Z0 - 2.5
    tx = QX + dx
    return [(RXB_X + dx, y_end - 1.0, RXB_Z0 + 8.0), (RXB_X + dx, y_end + 2.5, z_run), (tx, y_end + 2.5, z_run),
            (tx, TERM_Y, z_run), (tx, TERM_Y, AD_Z1 + 0.5)]


def make_board() -> dict[str, M]:
    """Olimex ESP32-S3-DevKit-Lipo-EA in its cradle, 18650 holder, antenna, USB-C adapter and TVS (enclosure frame).

    Board on the -x side, module (u.FL) towards the antenna wall (-y), USB-C towards +y; holder on
    the +x side, pushed towards +y. Envelopes with the conservative component heights.
    """
    mx = MODULE[0] / 2
    parts = {
        "pcb": box(BX0, BX1, BY0, BY1, PCB_Z0, PCB_Z1),
        "esp_module": box(BXC - mx, BXC + mx, BY0, BY0 + MODULE[1], PCB_Z1, MOD_Z1),
        "usb_c": union(*[box(BXC + d - 4.5, BXC + d + 4.5, BY1 - 7.5, BY1 + 0.5, PCB_Z1, PCB_Z1 + 3.3)
                         for d in (-USB_DX, USB_DX)]),
        "bat_jst": box(BX1 - 4.5, BX1 + 2.0, JST_Y - 3.0, JST_Y + 3.0, PCB_Z1, PCB_Z1 + 3.5),
    }
    # holder with leads: base, end plates with the contacts, low side walls; protected cell inside
    hz1 = HZ0 + HOLDER_H
    parts["holder"] = union(
        box(HX0, HX1, HY0, HY1, HZ0, HZ0 + 1.2),
        box(HX0, HX1, HY0, HY0 + 3.0, HZ0, hz1), box(HX0, HX1, HY1 - 3.0, HY1, HZ0, hz1),
        box(HX0, HX0 + 1.2, HY0, HY1, HZ0, HZ0 + 12.0), box(HX1 - 1.2, HX1, HY0, HY1, HZ0, HZ0 + 12.0))
    cy0 = (HY0 + HY1) / 2 - CELL_L / 2
    parts["battery"] = cyl_y(CELL_D / 2, cy0, cy0 + CELL_L, HXC, HZ0 + 1.2 + CELL_D / 2 + 0.01, 32)
    parts["bat_wire"] = tube(battery_wire_path(), 1.0)
    # FPC antenna on the -y end wall, as far as possible from the receiver coil and the cell
    parts["antenna"] = box(-ANT_L / 2, ANT_L / 2, ANT_Y0, ANT_Y0 + ANT_T, ANT_Z0, ANT_Z0 + ANT_W)
    parts["ant_cable"] = tube(antenna_cable_path(), 0.6)
    # USB-C male to screw-terminal adapter in the native socket: tongue, plug shell, terminal board
    aw = ADAPT[1] / 2
    parts["adapter"] = union(
        box(QX - 4.1, QX + 4.1, AD_Y0, BY1 + 0.5, USB_Z - 1.2, USB_Z + 1.2),
        box(QX - 5.0, QX + 5.0, BY1 + 0.5, BY1 + 8.0, USB_Z - 2.5, USB_Z + 2.5),
        box(QX - aw, QX + aw, BY1 + 8.0, AD_Y1, USB_Z - ADAPT[2] / 2, USB_Z - ADAPT[2] / 2 + 1.6),
        box(QX - aw, QX + aw, AD_Y1 - 7.0, AD_Y1, USB_Z - ADAPT[2] / 2 + 1.6, AD_Z1))
    # TVS across the two terminals, lying on the terminal block
    parts["tvs"] = union(cyl_x(TVS_D / 2, QX - TVS_L / 2, QX + TVS_L / 2, TERM_Y - 5.5, AD_Z1 - 5.5 + TVS_D / 2, 24),
                         cyl_x(0.4, QX - 4.0, QX + 4.0, TERM_Y - 5.5, AD_Z1 - 5.5 + TVS_D / 2, 12))
    return parts


def make_receiver() -> dict[str, M]:
    """Receiver stack bonded under the lid (enclosure frame, lid seated): coil, ferrite, board, output leads."""
    r0, r1 = COIL_ID / 2, COIL_OD / 2
    hx, hy = RX_BOARD[0] / 2, RX_BOARD[1] / 2
    return {
        "rx_coil": cyl(r1, RX_COIL_Z0, RX_COIL_Z1, 0.0, RX_COIL_Y) - cyl(r0, RX_COIL_Z0 - 1, RX_COIL_Z1 + 1, 0.0, RX_COIL_Y),
        "rx_ferrite": cyl(r1, RX_FERRITE_Z0, RX_COIL_Z0, 0.0, RX_COIL_Y),
        "rx_board": box(RXB_X - hx, RXB_X + hx, RXB_Y - hy, RXB_Y + hy, RXB_Z0, RXB_Z1),
        "wire_pos": tube(output_wire_path(0), 0.9),
        "wire_neg": tube(output_wire_path(1), 0.9),
    }


def board_envelopes() -> dict[str, M]:
    """Check-only volumes: undocumented components, the u.FL plug, the flashing plug (lid open)."""
    fx = BXC - USB_DX
    return {
        "components above the board": box(BX0 + COMP_EDGE, BX1 - COMP_EDGE, BY0, BY1, PCB_Z1, PCB_Z1 + COMP_TOP),
        "components under the board": box(BX0 + LEDGE + 0.5, BX1 - LEDGE - 0.5, BY0, BY1, PCB_Z0 - COMP_BOT, PCB_Z0),
        "u.FL plug clearance": box(BXC - MODULE[0] / 2, BXC + MODULE[0] / 2, BY0, BY0 + MODULE[1], MOD_Z1, MOD_Z1 + UFL_CLEAR),
        "flashing USB-C plug": box(fx - 6.2, fx + 6.2, BY1 + 0.5, BY1 + 0.5 + USB_PLUG_L, USB_Z - 3.5, USB_Z + 3.5),
    }
