"""Texts of the 3D viewer: part cards, annotations, commented details and metadata of the docking tab."""
from __future__ import annotations

from coil_mount import HOUSE_OUT
from layout import *  # noqa: F403 (derived dimensions)
from params import *  # noqa: F403 (parameters shared by every part)
from placement import Placement

# Exploded view: upward offset of each part (mm); the receiver goes up with the lid, layer by layer
EXPLODE = {"vhb": -14, "sole": -8, "base": 0, "vent": 0, "seal_ring": 45, "lid": 120, "rx_coil": 100, "rx_ferrite": 92,
           "rx_board": 78, "wire_pos": 70, "wire_neg": 70, "holder": 15, "battery": 15, "bat_wire": 15, "bat_jst": 15,
           "pcb": 15, "esp_module": 15, "usb_c": 15, "antenna": 15, "ant_cable": 15, "adapter": 35, "tvs": 45}


def fmt(v: float, d: int = 1) -> str:
    return f"{v:.{d}f}"


def dims(*v: float) -> str:
    return " × ".join(fmt(x, 1).removesuffix(".0") for x in v) + " mm"


def card(name: str, cat: str, role: str, size: str = "", note: str = "") -> dict[str, str]:
    return {"name": name, "cat": cat, "role": role, "size": size, "note": note}


def enclosure_cards(v: dict[str, float], has_sole: bool) -> dict[str, dict[str, str]]:
    cards = {
        "base": card("Enclosure base", "boitier", "Sealed body bonded to the deck. Spigot and ledge for the TPU ring at the top, "
                     "a snap arm on each end wall, board cradle and battery plinth printed in.",
                     dims(BODY_X, BODY_Y, BASE_H), "01_enclosure_base.stl · bottom on the bed · 4 perimeters, solid walls"),
        "lid": card("Lid (cap)", "boitier", f"Flat {fmt(LID_T)} mm plate with a {fmt(SKIRT_H)} mm skirt around the spigot; the receiver "
                    "coil is bonded in a recess underneath. A window in each end of the skirt takes a snap arm.",
                    dims(LID_X, LID_Y, LID_T + SKIRT_H), "02_enclosure_lid.stl · top face on the bed, skirt up"),
        "seal_ring": card("TPU seal ring", "boitier", f"Two lips: the inner one presses the spigot ({fmt(v['e_in'], 2)} mm), the outer one the skirt "
                          f"({fmt(v['e_out'], 2)} mm), {fmt(v['f_out'], 3)} N per mm. No clamping force, hence no screws.",
                          f"{fmt(v['ring_len'], 0)} mm long", "07_seal_ring_tpu.stl · TPU 95A, heel on the bed · smear of silicone grease"),
        "vent": card("Adhesive ePTFE vent", "quincaillerie", f"Ø{fmt(2 * VENT_PATCH_R, 0)} membrane over the Ø{fmt(2 * VENT_R, 0)} hole of the rear wall. "
                     "Mandatory: the lid is only held by the clips, the vent keeps the pressure from pushing it up in the sun.", "IP67", ""),
        "vhb": card("3M VHB tape", "quincaillerie", "Bonded to the deck without drilling the robot.", f"{fmt(VHB_T)} mm",
                    "Degrease with alcohol, wait 24 h before driving"),
    }
    if has_sole:
        cards["sole"] = card("Deck shim", "boitier", f"Takes up the deck crown (R {fmt(DECK_R, 0)} mm).", "", "06_deck_shim.stl · flat face on the bed")
    return cards


def electronics_cards(v: dict[str, float]) -> dict[str, dict[str, str]]:
    return {
        "holder": card("1 × 18650 holder with leads and JST plug", "electronique",
                       "Taped onto the printed plinth. Check the plug polarity with a multimeter before plugging it in: JST leads are not standardized.",
                       dims(HOLDER_L, HOLDER_W, HOLDER_H), f"{fmt(v['cell_under_ferrite'])} mm under the receiver ferrite"),
        "battery": card("Protected 18650 Li-ion cell", "electronique", "3,400–3,500 mAh. Protection is mandatory: the board has none.",
                        f"Ø{fmt(CELL_D)} × up to {fmt(CELL_L, 0)} mm", ""),
        "bat_wire": card("Holder leads", "electronique", "Around the receiver board, above the cradle pillars, to the 2-pin 2.0 mm socket.", "", ""),
        "bat_jst": card("Battery socket", "electronique", "2-pin, 2.0 mm pitch (JST PH), near a long edge of the board.", "", "Position to check on the board"),
        "pcb": card("Olimex ESP32-S3-DevKit-Lipo-EA board", "electronique",
                    "ESP32-S3-WROOM-1U N8R8 (external antenna), two USB-C, Li-ion charger at 100 mA without battery protection. "
                    "Clipped into the printed cradle, headers not soldered.", dims(BOARD_W, BOARD_L, PCB_T), ""),
        "esp_module": card("ESP32-S3-WROOM-1U module", "electronique", "u.FL socket on the module: its top is kept clear.", dims(*MODULE),
                           "65 °C ambient with octal PSRAM (85 °C with PSRAM ECC)"),
        "usb_c": card("The two USB-C sockets", "electronique", "The native USB one takes the receiver adapter; the USB-UART one (console, flashing) "
                      "stays free with the lid open.", "", f"{fmt(USB_PLUG_L, 0)} mm free for a straight plug"),
        "adapter": card("USB-C male adapter", "electronique", "USB-C male to screw-terminal board in the native socket: the receiver leads in its "
                        "VBUS and GND terminals, one ferrule each. Unplug it to take the lid away.", dims(*ADAPT), "Envelope to check against the part bought"),
        "tvs": card("TVS P6KE6.8A", "electronique", "Soldered across the two receiver leads just before the adapter terminals, band (cathode) on VBUS: "
                    "clips the spikes of the 5 V before the board.", "DO-15", "5.8 V stand-off"),
        "wire_pos": card("+ lead (red)", "electronique", "Receiver 5 V output to VBUS of the adapter.", "0.5 mm²", f"{fmt(OUT_WIRE_L, 0)} mm, slack coiled"),
        "wire_neg": card("− lead (black)", "electronique", "Receiver ground to GND of the adapter.", "0.5 mm²", ""),
        "antenna": card("Flexible 2.4 GHz antenna (FPC), u.FL cable", "electronique",
                        f"Bonded inside the −y end wall, {fmt(v['gap_ant_coil'])} mm from the receiver coil and {fmt(v['gap_ant_cell'])} mm from the cell.",
                        dims(ANT_L, ANT_W), f"Cable {fmt(ANT_CABLE[0], 0)}–{fmt(ANT_CABLE[1], 0)} mm, slack coiled on the floor"),
        "ant_cable": card("Antenna u.FL cable", "electronique", "From the module over its end, a loose loop on the floor, up to the antenna.", "Ø1.13 mm", "Bend radius ≥ 5 mm"),
        "rx_coil": card("Receiver coil", "electronique", f"Bonded in the recess under the lid, {fmt(COIL_GAP_NOM, 0)} mm from the transmitter coil when docked.",
                        f"Ø{fmt(COIL_ID, 0)}/{fmt(COIL_OD, 0)} × {fmt(COIL_T)} mm", "Long-range 24 V → 5 V module pair"),
        "rx_ferrite": card("Ferrite sheet", "electronique", "Behind the receiver coil: keeps the field away from the board and the cell, raises the coupling.",
                           f"Ø{fmt(COIL_OD, 0)} × {fmt(FERRITE_T)} mm", "Flexible, self-adhesive"),
        "rx_board": card("Receiver board", "electronique", "Rectifier and 5 V regulator, on foam tape under the ferrite; its output feeds the USB-C adapter.",
                         dims(*RX_BOARD), "Envelope from the vendor figures — TO CHECK"),
    }


def mount_cards(pl: Placement) -> dict[str, dict[str, str]]:
    return {
        "house_body": card("Coil housing", "support", f"Fixed under the roof, {fmt(AIR_NOM)} mm above the lid when docked. Transmitter coil on its "
                           f"{fmt(HOUSE_FLOOR)} mm floor, board on the +x side, captive M6 nuts in the lugs, weep hole, 45° lead-in.",
                           dims(HOUSE_OUT, 2 * ROD_Y + LUG, HOUSE_H), "03_coil_housing.stl · floor on the bed"),
        "house_cap": card("Housing cap", "support", "Clamped by the rod nuts; the PG7 gland goes through it.", dims(HOUSE_OUT, 2 * ROD_Y + LUG, HOUSE_CAP_T),
                          "04_housing_cap.stl · flipped, tongue up"),
        "tx_coil": card("Transmitter coil", "support", "On the housing floor, centered over the receiver coil.", f"Ø{fmt(COIL_ID, 0)}/{fmt(COIL_OD, 0)} × {fmt(COIL_T)} mm", ""),
        "tx_ferrite": card("Ferrite sheet", "support", "Over the transmitter coil, towards the roof.", f"Ø{fmt(COIL_OD, 0)} × {fmt(FERRITE_T)} mm", ""),
        "tx_board": card("Transmitter board", "support", "24 V input. Never reverse its supply.", dims(*TX_BOARD), "Envelope with its heatsink — TO CHECK"),
        "gland": card("PG7 cable gland", "support", "Through the cap: the cable comes down from the roof.", "IP68, cable 3–6.5 mm", ""),
        "cable": card("24 V cable", "support", "2 × 0.75 mm² outdoor flexible, 3 m, to a 24 V adapter in the protected socket, through a Schottky diode "
                      "against a reversed plug.", "", "Do not tap the Mammotion station"),
        "cable_in": card("Wires inside the housing", "support", "From the gland to the + and − input of the transmitter board.", "", ""),
        "bracket": card("Roof bridge", "support", "VHB-bonded under the garage roof, carries the two rods.",
                        dims(BR_Y, BR_X, BR_PLATE + BR_GAP + BR_BAR + BR_BOSS), "05_roof_bridge.stl"),
        "rod": card("Stainless M6 threaded rods", "support", "One turn of a nut moves the housing by 1 mm.", f"2 × {pl.rod_len} mm", ""),
        "nut": card("M6 nuts", "support", "Height setting and locking.", "", ""),
        "camera": card("LUBA 2 camera", "robot", f"The lid stays {fmt(CAM_TOP - pl.lid_top)} mm below its top.", "", ""),
        "rain_sensor": card("Rain sensor", "robot", "Keep at least 30 mm clear around it.", "", ""),
    }


def annotation(text: str, p, grp: str = "robot", dz: float = 0.0, dx: float = 0.0, dy: float = -40.0) -> dict:
    return {"text": text, "p": [round(c, 2) for c in p], "grp": grp, "dz": dz, "dx": dx, "dy": dy}


def annotations(pl: Placement, v: dict[str, float], has_sole: bool) -> dict[str, dict]:
    bx, by, bz = pl.box_x, BOX_Y, pl.box_z
    hx, hy, hz = pl.house_x, pl.house_y, pl.house_z
    e = EXPLODE
    notes = {
        "ring": annotation("TPU ring, 2 lips", (bx + 20, by + BODY_Y / 2 + RING_ROOT_OUT, bz + LEDGE_Z + 2), dz=e["seal_ring"], dx=60, dy=-50),
        "spigot": annotation("Spigot + ledge", (bx - BODY_X / 2 - SPIGOT_T, by + 20, bz + LEDGE_Z + 2), dx=-70, dy=-30),
        "skirt": annotation(f"Skirt {fmt(SKIRT_H, 0)} mm", (bx + LID_X / 2, by - 30, bz + SKIRT_Z0 + 3), dz=e["lid"], dx=70, dy=40),
        "arm": annotation("Snap arm: press through the window", (bx, by + BODY_Y / 2 + NOSE_TIP, bz + ARM_CATCH_Z), dx=70, dy=10),
        "vent": annotation("ePTFE vent (mandatory)", (bx - BODY_X / 2 - 0.4, by + VENT_Y, bz + VENT_Z), dx=-60, dy=30),
        "vhb": annotation(f"VHB {fmt(VHB_T)} mm, deck not drilled", (bx + BODY_X / 2 - 2, by - 30, bz - VHB_T / 2), dz=e["vhb"], dx=60, dy=45),
        "battery": annotation("Protected 18650", (bx + HXC, by + (HY0 + HY1) / 2, bz + HZ0 + HOLDER_H - 0.5), dz=e["battery"], dx=70, dy=30),
        "esp": annotation("ESP32-S3-WROOM-1U", (bx + BXC, by + BY0 + MODULE[1] / 2, bz + MOD_Z1), dz=e["esp_module"], dx=-60, dy=-40),
        "usb": annotation("2 × USB-C: receiver + flashing", (bx + BXC - USB_DX, by + BY1, bz + PCB_Z1 + 3.3), dz=e["usb_c"], dx=-60, dy=35),
        "adapter": annotation("USB-C male adapter", (bx + QX, by + AD_Y1 - 4, bz + AD_Z1), dz=e["adapter"], dx=-60, dy=-30),
        "tvs": annotation("TVS P6KE6.8A", (bx + QX, by + TERM_Y - 5.5, bz + AD_Z1 - 1.0), dz=e["tvs"], dx=-70, dy=10),
        "antenna": annotation("FPC antenna (u.FL)", (bx, by + ANT_Y0, bz + ANT_Z0 + ANT_W / 2), dz=e["antenna"], dx=-55, dy=-50),
        "rx_coil": annotation(f"Receiver coil Ø{fmt(COIL_OD, 0)}", (bx + 38, by + RX_COIL_Y, bz + RX_COIL_Z0), dz=e["rx_coil"], dx=70, dy=-30),
        "rx_board": annotation("Receiver board", (bx + RXB_X, by + RXB_Y, bz + RXB_Z0), dz=e["rx_board"], dx=60, dy=40),
        "ferrite": annotation("Ferrite sheet", (bx - 38, by + RX_COIL_Y, bz + RX_FERRITE_Z0), dz=e["rx_ferrite"], dx=-70, dy=-20),
        "gap": annotation(f"Air {fmt(AIR_NOM)} mm · coils {fmt(COIL_GAP_NOM, 0)} mm", (bx - 30, hy, pl.lid_top + AIR_NOM / 2), dx=-80, dy=-20),
        "tx_coil": annotation("Transmitter coil", (hx + 38, hy, hz + TX_COIL_Z0), grp="tx", dx=70, dy=-20),
        "rod": annotation("M6 rod: 1 turn = 1 mm", (hx, hy + ROD_Y, (pl.clamp_top + pl.low_nut_bottom) / 2), grp="tx", dx=70, dy=0),
        "gland": annotation("PG7 gland, 24 V cable", (hx + PG7_X, hy, pl.cap_top + 4), grp="tx", dx=-60, dy=-30),
        "psu": annotation("24 V adapter at the socket", (hx + PG7_X - 60, hy, pl.cap_top + 40), grp="tx", dx=-50, dy=-60),
        "chamfer": annotation("45° lead-in", (hx + HOUSE_OUT / 2 - HOUSE_LEAD / 2, hy - 20, hz + HOUSE_LEAD / 2), grp="tx", dx=60, dy=10),
        "camera": annotation(f"Camera: +{fmt(CAM_TOP - pl.lid_top, 0)} mm", (CAM_X0 + 30, 0, CAM_TOP - 3), dx=40, dy=-50),
        "rain": annotation("Rain sensor (kept clear)", (250, 74, DECK_Z + 2.5), dx=40, dy=40),
    }
    if has_sole:
        notes["sole"] = annotation("Deck shim", (bx, by - BODY_Y / 2 + 4, pl.sole_top - 1), dz=e["sole"], dx=-60, dy=40)
    return notes


def detail(title, text, mode, notes, cam, target=(0, 0, 0), explode=0.0, section=None) -> dict:
    return {"title": title, "text": text, "mode": mode, "notes": notes, "cam": cam, "target": target, "explode": explode, "section": section}


def details(v: dict[str, float], has_sole: bool) -> list[dict]:
    return [
        detail("Seal", f"TPU ring on the ledge of the spigot: the inner lip presses the spigot by {fmt(v['e_in'], 2)} mm, the outer lip the skirt by "
               f"{fmt(v['e_out'], 2)} mm. The seal force stays inside the walls: no screws, about {fmt(v['push_greased'], 0)} N to push the lid on "
               "with silicone grease. The skirt covers the joint.",
               "boitier", ["ring", "spigot", "skirt"], cam=(26, 58, 12), target=(BODY_X / 2 + 3, 20, LEDGE_Z + 1.5), section={"axis": "y", "offset": 20}),
        detail("Snap arms", f"An arm on each end wall hooks into a window of the skirt ({fmt(ARM_ENGAGE)} mm of catch). To open: press both noses "
               f"through the windows (about {fmt(v['arm_push'], 0)} N each) and lift the lid.",
               "boitier", ["arm", "skirt"], cam=(80, 14, 10), target=(0, BODY_Y / 2 + 3, ARM_CATCH_Z + 2), section={"axis": "x", "offset": 0}),
        detail("Wireless charging", f"Docked, the coils are {fmt(COIL_GAP_NOM, 0)} mm apart ({fmt(AIR_NOM)} mm of air above the lid): about "
               f"{fmt(v['i_worst'], 2)} A even {fmt(v['rho'], 0)} mm off center, {I_NEED} A needed. Height window +{fmt(v['win_up'])} / −{fmt(v['win_down'])} mm, "
               "nothing touches, no contact to clean.",
               "support", ["gap", "rx_coil", "tx_coil", "ferrite"], cam=(0, 230, 40), target=(0, RX_COIL_Y, BASE_H + LID_T + AIR_NOM / 2),
               section={"axis": "y", "offset": RX_COIL_Y}),
        detail("Electronics and wiring", "Board clipped into the cradle, protected 18650 on the plinth, antenna inside the end wall. Under the lid: "
               "receiver coil, ferrite and receiver board, whose leads, with the TVS soldered across them, end in the USB-C adapter; unplug it "
               "to take the lid away.",
               "boitier", ["battery", "esp", "usb", "antenna", "adapter", "tvs", "rx_board", "rx_coil"], cam=(190, 150, 170), target=(0, 0, 60), explode=0.75),
        detail("Coil mount", "Housing hung from the roof bridge by two M6 rods (one turn of a nut = 1 mm), set about "
               f"{fmt(AIR_NOM, 0)} mm above the lid. PG7 gland in the cap, 24 V adapter in the protected socket.",
               "support", ["rod", "gland", "chamfer", "tx_coil", "gap", "psu"], cam=(-260, 260, 120), target=(0, RX_COIL_Y, 80)),
        detail("On the LUBA 2", f"Bonded behind the camera, offset by {fmt(abs(BOX_Y), 0)} mm to keep the rain sensor clear.",
               "ensemble", ["camera", "rain", "vhb"] + (["sole"] if has_sole else []), cam=(330, 330, 260), target=(30, 30, 0)),
    ]


def metadata(pl: Placement, v: dict[str, float]) -> dict[str, float]:
    return {"boxX": pl.box_x, "boxY": BOX_Y, "boxZ": pl.box_z, "baseH": BASE_H, "lidTop": pl.lid_top,
            "underMax": (HOUSE_OUT + LID_X) / 2, "airNom": AIR_NOM, "gapNom": COIL_GAP_NOM, "windowUp": v["win_up"],
            "windowDown": v["win_down"], "currentWorst": v["i_worst"], "offsetWorst": v["rho"], "sweepGap": v["sweep_gap"],
            "roofZ": ROOF_Z, "explodeLift": EXPLODE_LIFT}
