"""Derived dimensions of the enclosure, its closure, the coil stacks and the electronics layout (enclosure frame)."""
from __future__ import annotations

import math

from params import *  # noqa: F403 (parameters shared by every part)

# --------------------------------------------------------------------------------------
# Enclosure and screwless closure. Offsets are measured outwards from the outer face of the body.
# --------------------------------------------------------------------------------------
BODY_X, BODY_Y = IN_X + 2 * WALL, IN_Y + 2 * WALL
R_BODY = R_IN + WALL
# TPU ring: where each free lip tip would be, hence the skirt position for the design interference
LIP_IN_REACH = RING_LIP_L * math.sin(math.radians(RING_LIP_IN))
LIP_OUT_REACH = RING_LIP_L * math.sin(math.radians(RING_LIP_OUT))
RING_ROOT_IN = SPIGOT_T + RING_CLEAR                      # inner face of the heel
RING_ROOT_OUT = RING_ROOT_IN + RING_HEEL[0]               # outer face of the heel
SK_IN = RING_ROOT_OUT + LIP_OUT_REACH - RING_E_OUT        # inner face of the skirt
SK_OUT = SK_IN + SKIRT_T
RING_E_IN = LIP_IN_REACH - RING_CLEAR                     # interference of the inner lip on the spigot
RING_Z_ROOT = LEDGE_Z + RING_HEEL[1]                      # lips start on top of the heel
LEDGE_Z0 = LEDGE_Z - LEDGE_H                              # bottom of the vertical part of the ledge
LEDGE_OUT = SPIGOT_T + LEDGE_W
LID_X, LID_Y = BODY_X + 2 * SK_OUT, BODY_Y + 2 * SK_OUT
R_LID = R_BODY + SK_OUT
# Snap arms (at y = ±BODY_Y/2) and the windows of the skirt
ARM_D1 = ARM_GAP + ARM_T                                  # outer face of the arm
NOSE_TIP = SK_IN + ARM_ENGAGE
NOSE_H = NOSE_TIP - ARM_D1 + 0.5                          # 45° lead-in, 0.5 mm flat at the tip
ARM_CATCH_Z = ARM_ROOT_Z + ARM_L
NOSE_TOP_Z = ARM_CATCH_Z + NOSE_H
WIN_Z0, WIN_Z1 = ARM_CATCH_Z - WINDOW_CLEAR[0], NOSE_TOP_Z + WINDOW_CLEAR[1]
SKIRT_Z0 = WIN_Z0 - SKIRT_BELOW_WINDOW                    # bottom of the skirt, lid seated
SKIRT_H = BASE_H - SKIRT_Z0

# --------------------------------------------------------------------------------------
# Coil stacks. Receiver: recess in the lid underside, tape, coil, ferrite, foam, receiver board.
# Transmitter (housing frame, z = 0 under the housing floor): floor, tape, coil, ferrite, board.
# --------------------------------------------------------------------------------------
RX_COIL_Z1 = BASE_H + COIL_RECESS - TAPE_T
RX_COIL_Z0 = RX_COIL_Z1 - COIL_T
RX_FERRITE_Z0 = RX_COIL_Z0 - FERRITE_T
RXB_Z1 = RX_FERRITE_Z0 - FOAM_T
RXB_Z0 = RXB_Z1 - RX_BOARD[2]
TX_COIL_Z0 = HOUSE_FLOOR + TAPE_T
TX_COIL_Z1 = TX_COIL_Z0 + COIL_T
TX_FERRITE_Z1 = TX_COIL_Z1 + FERRITE_T
TXB_Z0 = TX_FERRITE_Z1 + FOAM_T
# Coil-to-coil distance = receiver coil top → lid top + air gap + housing floor + tape
COIL_STACK = (BASE_H + LID_T - RX_COIL_Z1) + TX_COIL_Z0
AIR_NOM = COIL_GAP_NOM - COIL_STACK                       # lid top to housing underside, robot docked

# --------------------------------------------------------------------------------------
# Electronics layout. Board on the -x side (module towards the antenna wall, -y), battery holder
# on the +x side, receiver board between them under the coil.
# --------------------------------------------------------------------------------------
PCB_Z0 = PCB_Z1 - PCB_T
BX0 = -IN_X / 2 + WALL_GAP + POST_T + CRADLE_GAP
BX1 = BX0 + BOARD_W
BXC = (BX0 + BX1) / 2
BY1 = IN_Y / 2 - USB_PLUG_L - 1.0                  # USB end: room for a straight flashing plug
BY0 = BY1 - BOARD_L
MOD_Z1 = PCB_Z1 + MODULE[2]
USB_Z = PCB_Z1 + 1.65                              # axis of the USB-C sockets
HX1 = IN_X / 2 - 0.6                               # holder on the +x side, pushed towards +y (away from the antenna)
HX0 = HX1 - HOLDER_W
HXC = (HX0 + HX1) / 2
HY1 = IN_Y / 2 - 2.5
HY0 = HY1 - HOLDER_L
JST_Y = BY0 + BAT_JST_Y
ANT_Y0 = -IN_Y / 2 + 0.02                          # antenna bonded to the -y end wall
ANT_FEED = (-ANT_L / 2 + 2.0, ANT_Y0 + ANT_T + 0.6, ANT_Z0 + ANT_W / 2)
QX = BXC + USB_DX                                  # native USB-C socket (receiver adapter), holder side
AD_Y0 = BY1 + 0.5 - ADAPT_TONGUE                   # adapter: tongue in the socket, body outside
AD_Y1 = AD_Y0 + ADAPT[0]
AD_Z1 = USB_Z + ADAPT[2] / 2
TERM_Y = AD_Y1 - 3.0                               # screw terminals at the far end of the adapter
RXB_X = (BX1 + CRADLE_GAP + POST_T + HX0 - 1.6) / 2   # receiver board, centered between cradle and plinth
RXB_Y = RX_COIL_Y
