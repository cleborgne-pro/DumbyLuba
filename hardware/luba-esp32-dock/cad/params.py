"""Parameters of the ESP32 enclosure model: the values to adjust after measuring on site.

Plain module-level constants in mm (unless stated otherwise). Every module of the generator reads
them with `from params import *`, so a parameter has a single definition. The derived dimensions
live in layout.py.
"""


# Electronics: Olimex ESP32-S3-DevKit-Lipo-EA (Rev B) held in a printed cradle, protected 18650 in
# a separate holder with leads and a JST plug, flexible 2.4 GHz antenna on a u.FL cable, USB-C
# male adapter in the native USB socket, fed by the wireless receiver.
BOARD_L, BOARD_W, PCB_T = 55.88, 27.94, 1.6       # PCB from the Rev B gerbers, no mounting holes
COMP_TOP, COMP_BOT = 4.0, 2.0                     # component height above / below the PCB: not documented, conservative
COMP_EDGE = 1.5                                   # strip along the long edges kept free of components (header rows)
MODULE = (18.0, 19.2, 3.2)                        # ESP32-S3-WROOM-1U (x, y, z), flush with the -y end of the board
UFL_X = 4.0                                       # u.FL cable exit, x from the board axis: corner not documented,
UFL_CLEAR = 3.0                                   # so the whole module top is kept clear by this much
USB_DX = 7.0                                      # the two USB-C sockets at the +y end, at ±USB_DX from the axis — TO CHECK
USB_PLUG_L = 22.0                                 # rigid length of a straight USB-C cable plug (flashing, lid open)
BAT_JST_Y = 22.0                                  # 2-pin 2.0 mm battery socket on the +x long edge, from the -y end — TO CHECK
PCB_Z1 = 15.0                                     # top of the PCB above the underside of the base
# Board cradle printed with the base: 4 corner pillars (ledge under the PCB + side wall), end stops
# on the module side, one snap arm per long side. The headers are not soldered.
CRADLE_GAP, POST_T, POST_LEN, LEDGE, WALL_GAP = 0.25, 1.6, 6.0, 2.0, 0.8
SNAP_T, SNAP_W, SNAP_HOOK, SNAP_Y = 1.2, 5.0, 0.6, 14.0   # SNAP_Y: arm axis from the +y (USB) end
SNAP_STRAIN_MAX = 0.02                            # ASA
# 1 × 18650 holder with leads and JST plug: envelope including the cell (conservative), on a printed plinth
HOLDER_L, HOLDER_W, HOLDER_H = 78.0, 21.0, 20.0
HZ0 = 5.0                                          # top of the plinth above the underside of the base
CELL_D, CELL_L = 18.6, 70.0                        # protected cell (the board has no battery protection)
# Flexible (FPC) 2.4 GHz antenna with a u.FL cable, bonded to the inside of the -y end wall
ANT_L, ANT_W, ANT_T = 45.0, 10.0, 0.3
ANT_Z0 = 6.0                                       # bottom edge of the antenna above the underside of the base
ANT_CABLE = (100.0, 150.0)                         # cable lengths sold
ANT_CLEAR_MIN = 20.0                               # minimum distance to the cell
ANT_COIL_MIN = 20.0                                # minimum distance to the receiver coil and its ferrite — RSSI TO CHECK
# USB-C male to screw-terminal adapter (envelope, tongue in the socket) and TVS across VBUS/GND
ADAPT = (24.0, 15.0, 9.0)                          # length (y, tongue included), width (x), height (z) — TO CHECK
ADAPT_TONGUE = 6.5                                 # plug tongue inside the socket
TVS_D, TVS_L = 3.6, 7.6                            # P6KE6.8A, DO-15 body
OUT_WIRE_L = 150.0                                 # receiver output leads: enough slack to lay the lid beside the base

# Wireless power: long-range 24 V → 5 V module pair (PMD Way "Long range 5V 5A", formerly DFRobot
# FIT0702). Vendor figures: coils ID 70, OD 88 (receiver 83 at DFRobot) × 1.3 mm; transmitter board
# 28 × 17 mm, receiver board 64 × 25 × 16 mm; coils at least 8 mm apart; output current versus the
# coil-to-coil distance below (the page writes "1.5mA" at 18 and 20 mm, read as 1.5 A).
COIL_ID, COIL_OD, COIL_T = 70.0, 88.0, 1.3
RX_COIL_OD = 83.0                                  # DFRobot figure, used for the coupling (88 kept for the fit)
COIL_GAP_MIN = 8.0                                 # vendor minimum
COIL_TABLE = ((8.0, 5.0), (10.0, 4.0), (12.0, 3.0), (15.0, 2.5), (20.0, 1.5), (25.0, 0.8), (30.0, 0.6), (40.0, 0.2))
I_NEED = 0.5                                       # A at 5 V: board ~0.25 A on average + 0.1 A charge, with margin;
                                                   # Wi-Fi peaks above it are carried by the cell (power path)
COIL_GAP_NOM = 13.0                                # nominal coil-to-coil distance, robot docked
WINDOW_MIN = 3.0                                   # height window required on each side of the nominal
FERRITE_T = 0.4                                    # flexible ferrite sheet behind each coil
TAPE_T = 0.15                                      # thin double-sided tape (coil on the lid, coil on the housing floor)
RX_BOARD = (25.0, 64.0, 16.0)                      # receiver board envelope (x, y, z), bonded under the ferrite — TO CHECK
FOAM_T = 1.0                                       # double-sided foam tape under the ferrite
TX_BOARD = (28.0, 17.0, 12.0)                      # transmitter board envelope with its heatsink, on the +x side — TO CHECK
METAL_COIL_MIN = 10.0                              # metal parts (rods, nuts) kept this far from a coil winding
CELL_FERRITE_MIN = 1.5                             # steel can of the cell under the receiver ferrite

# Enclosure (local frame: origin at the center of the underside, x = direction of travel, y = across)
IN_X, IN_Y, IN_H = 92.0, 110.0, 26.0   # the receiver coil (Ø88) lies under the lid
R_IN = 4.0
WALL = 3.0
FLOOR = 3.0                            # flat bottom, VHB-bonded to the deck
BASE_H = FLOOR + IN_H                  # 29
LID_T = 3.0                            # flat lid: the receiver coil is bonded under it
LID_CH = 1.5                           # top edge chamfer
COIL_RECESS = 0.4                      # locating recess for the receiver coil in the lid underside
RX_COIL_Y = 9.0                        # receiver coil center, enclosure frame (away from the antenna wall)
VHB_T = 1.1                            # thickness of the VHB tape under the enclosure
# Deck crown under the enclosure — TO MEASURE. 0 = flat deck: the flat bottom is bonded directly.
# Otherwise: lay a ruler across the deck where the enclosure goes, measure the sag h (mm)
# at the middle of a chord c (mm); DECK_R = c² / (8 h) + h / 2. A printed shim takes up the crown.
DECK_R = 0.0
DECK_CROWN_Y = 0.0                     # y of the top of the crown (robot axis)
SOLE_MIN = 1.5                         # minimum shim thickness
# Adhesive ePTFE vent on the rear wall (-x), below the lid skirt: mandatory, the lid is only held by clips
VENT_Y, VENT_Z, VENT_R, VENT_PATCH_R = 40.0, 7.5, 2.0, 6.0

# Screwless closure. The lid is a cap: its skirt surrounds a spigot at the top of the base walls.
# A printed TPU ring with two lips (V section) sits on a ledge of the spigot: the inner lip presses
# the spigot, the outer lip the inside of the skirt. The seal force stays inside the walls, so the
# two snap arms of the base (one at each ±y end) only keep the lid down.
SPIGOT_T = 1.5                         # spigot thickness outside the wall, top of the base
SPIGOT_CH = 0.8                        # 45° chamfer on its top outer edge (the ring goes on over it)
LEDGE_Z = 24.0                         # top of the ledge carrying the ring heel
LEDGE_W, LEDGE_H = 1.9, 1.2            # ledge beyond the spigot face, vertical part (a 45° chamfer below)
# TPU 95A ring, printed heel down (V opening up), as it is fitted
RING_HEEL = (1.4, 1.0)                 # width (radial), height
RING_CLEAR = 0.3                       # heel inner face to the spigot face
RING_LIP_T, RING_LIP_L = 0.8, 3.0      # lip thickness (2 perimeters of a 0.4 nozzle), length
RING_LIP_IN, RING_LIP_OUT = 15.0, 25.0  # lip angles from vertical: inner lip leans in, outer lip leans out
RING_E_OUT = 0.5                       # design interference of the outer lip against the skirt
RING_TOL = 0.25                        # print tolerance on each interference: still in contact at −, strain checked at +
RING_STRAIN_MAX = 0.10                 # bending strain at the lip root
TPU_E = 44.0                           # MPa, TPU 95A (Gent's relation from the Shore hardness), ±30 %
MU_TPU = (0.3, 0.6)                    # TPU on ASA, greased / dry
SKIRT_T = 2.4                          # lid skirt thickness
SKIRT_CH = 1.0                         # 45° lead-in on its inner bottom edge
# Snap arms of the base (±y ends) and windows in the skirt
ARM_W, ARM_T, ARM_GAP = 12.0, 1.6, 1.4  # width, thickness, room behind it to flex inwards
ARM_L = 13.0                           # free length, root to the catch face
ARM_ROOT_Z = 3.5                       # top of the root block
ARM_ENGAGE = 0.9                       # nose beyond the skirt inner face, closed
ARM_STRAIN_MAX = 0.02                  # ASA
WINDOW_CLEAR = (0.2, 0.6)              # window below / above the nose, lid seated
SKIRT_BELOW_WINDOW = 2.5               # skirt strip under each window
E_ASA = 2000.0                         # MPa

# Coil housing under the garage roof (local frame: origin at the center of its underside)
HOUSE_IN = 92.0                        # square cavity side (the coil and its tape)
HOUSE_R = 6.0
HOUSE_WALL, HOUSE_FLOOR = 2.5, 1.5
HOUSE_H, HOUSE_CAP_T = 20.0, 3.0
HOUSE_LEAD = 4.0                       # 45° lead-in chamfer on the lower +x edge
PG7_D, PG7_X = 12.5, -28.0             # PG7 cable gland through the cap (cable from the roof), its x
ROD_Y = 60.0                           # M6 rods at y = ±ROD_Y, nuts 10 mm outside the coil
LUG = 16.0                             # lug around each rod (width), captive M6 nut inside
ADJ_MIN = 8.0                          # minimum required adjustment travel, up and down
S_MIN = 1.0                            # housing above the lid at the top of the height window, at least
EXPLODE_LIFT = 170.0                   # exploded view: housing and bridge raised by this much

# Bridge bonded under the garage roof (local frame: origin under the roof, z negative downwards)
BR_X, BR_Y, BR_PLATE, BR_GAP, BR_BAR, BR_BOSS = 140.0, 56.0, 4.0, 30.0, 6.0, 10.0

# Docking scatter assumed for the coupling check — TO MEASURE on site
DOCK_DX, DOCK_DY = 20.0, 15.0          # along / across the docking direction

# Placement on the robot and the station — TO MEASURE
DECK_Z = 228.0       # height of the top of the deck behind the camera
CAM_X0 = 255.0       # rear of the camera module (robot frame, robot center = 0)
CAM_TOP = 273.0      # top of the camera
CAM_GAP = 15.0       # gap between the rear of the camera and the front of the lid
BOX_Y = -35.0        # lateral offset, on the side opposite the rain sensor
ROOF_Z = 375.0       # underside of the garage roof, robot docked

# Hardware
NUT_M6_H, WASHER_M6_T = 5.2, 1.6
ROD_TOP_MARGIN = 2.0
