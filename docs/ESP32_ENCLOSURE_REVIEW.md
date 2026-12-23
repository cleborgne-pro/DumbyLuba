# ESP32 enclosure review of 2026-11-18: board, charging at the base, screwless enclosure

Status: design, 2026-11-18. Nothing is built or measured yet. Request of the user: check that the ESP32 is still the right
choice, look for a simpler and more reliable way to charge it at the base than the hand-made spring blades, then remodel
the enclosure without screws where they are not needed, with a TPU seal and the detail of the cables and connections.

Outcome: **the ESP32-S3 and the Olimex board stay**; the blades are replaced by a **long-range wireless power module
pair** (24 V → 5 V, coils Ø88 mm); the enclosure becomes a **cap lid without screws**, sealed by a **printed TPU ring
with two lips** and held by **two snap arms**. Model, checks and print files: [hardware/luba-esp32-dock](../hardware/luba-esp32-dock/README.md).

This reverses the user's decision of 2026-10-27, which dropped the Qi charging for contacts
([CONTACT_CHARGING_DESIGN.md](CONTACT_CHARGING_DESIGN.md)): the Qi set only worked between 2 and 8 mm, the long-range pair
from 8 to more than 20 mm (section 2). The contact design stays in the history: the last model with the blades is commit
`e3732ecb` (`hardware/luba-esp32-dock` at that commit).

Legend: **[E]** established in the repository; **[S]** read on a source page (vendor, datasheet, manual), not measured;
**[C]** calculated by the generator; **[A]** assumed, to be checked.

## 1. Is the ESP32 still the right choice?

What the gateway has to do: BLE central to the robot a few centimetres away, Wi-Fi station across the garden (external
antenna inside a sealed box), route tracking on its own during Wi-Fi drops (firmware `gateway-0.6.0`, about 1 MB route
blobs in PSRAM, two worker tasks, two 4 MB OTA slots) [E], on a protected 18650 charged only while docked.

| Option | For | Against | Verdict |
|---|---|---|---|
| **ESP32-S3** (Olimex ESP32-S3-DevKit-Lipo-EA, today) | firmware done and tested on the board, OTA, u.FL, 8 MB PSRAM, power path, 5 V and battery sense already read by the firmware, €7.95 [E, S] | 100 mA charge, no cell protection, 65 °C module with octal PSRAM | **keep** |
| ESP32-C5 (dual-band Wi-Fi 6) | 85 °C module, PSRAM up to 8 MB [S] | single core; Wi-Fi and BLE still share the radio by time slots, also on 5 GHz [S]; 5 GHz reaches less far across a garden [A] | no gain here |
| ESP32-C6 | cheap | no PSRAM [S]: cannot hold the route blobs | no |
| Raspberry Pi Zero 2 W | Linux | about 120 mA at 5 V idle [S], 12–30 s boot [S], SD-card wear, no u.FL, boost converter needed [A] | no |
| Android phone (Redmi, in service) | same Kotlin code as the Fold, accelerometer for the terrain | Android kills background work, a pouch battery in the sun swells, stops charging above about 45 °C, no external antenna, heavy [A] | stays the reference gateway until the ESP32 is tried on the robot |

Other ESP32-S3 boards checked [S]: **Unexpected Maker FeatherS3[D]** (300 mA charge, MAX17048 fuel gauge, u.FL through an
RF switch, quad PSRAM; about €20, EU stock uncertain; the firmware would need the QSPI PSRAM mode, the RF-switch GPIO
and the fuel gauge), **DFRobot FireBeetle 2 ESP32-S3-U** (1 A switching charger, octal PSRAM, sense lines not
documented, about €22.50), Seeed XIAO ESP32S3 (50/100 mA, no battery ADC), LILYGO T-Energy-S3 (18650 on board, PCB
antenna, sold out), SparkFun Thing Plus ESP32-S3 and Adafruit ESP32-S3 Feather (PCB antenna or 2 MB PSRAM), Waveshare
ESP32-S3-DEV-KIT-N16R8-U (no charger). None is worth a firmware port today.

Three limits of the Olimex board, with their answer:

1. **Charge current 100 mA** (BL4054B, PROG resistor R4 = 10 kΩ, "I(Bat) = 1000/Rprog") [S, Rev B schematic, the only
   revision published]. The LUBA 2 AWD mows about 180 min and charges about 150 min per cycle (manual, 3000/5000
   versions) [S]: at 100–150 mA the gateway uses 300–450 mAh per cycle and gets back at most 250 mAh [C]. The cell
   (3,400 mAh) only drifts down during long series of cycles; the nights at the base (12 h × 100 mA) make up for it.
   If the level drifts on site, replace R4 by 3.3 kΩ (about 300 mA; one 0402 resistor to solder). The wireless supply
   gives 0.96 A even 25 mm off center (section 2), so it would carry the higher current.
2. **65 °C ambient** for the ESP32-S3-WROOM-1U **N8R8** (octal PSRAM); **85 °C with PSRAM ECC** enabled, which costs 1/16 of
   the PSRAM [S, Espressif datasheet]. Proposed for the firmware (not done here): enable `CONFIG_SPIRAM_ECC_ENABLE` in the
   gateway's IDF configuration, after checking the free PSRAM with the largest routes. Meanwhile: light-coloured ASA,
   and log the internal temperature in summer.
3. **No cell protection and no NTC input**: a protected 18650 stays mandatory [E]; charging only happens docked, in the
   shade of the garage roof.

## 2. Charging at the base

What was wrong with the blades: two blades cut from 1.4310 spring strip and bent by hand, a ±2.5 mm height window that
the docking height may not hold (grass under the front wheels, tyre wear, moved station), a setting with a 3.0 mm gauge,
5 V DC on bare stainless in the rain [E, CONTACT_CHARGING_DESIGN.md].

| Option | Height window | Exposed metal | Ready-made | Verdict |
|---|---|---|---|---|
| Hand-made blades on plates (design of 2026-10-27) | +2.5 / −2.5 mm [C] | yes, 5 V DC | no | replaced |
| AGV/AMR docking contacts (Conductix Nano+, RoboPad, TE AMR kit) | 4–10 mm | yes | yes, but 25–100 A, ≥ 90 mm, indoor [S] | no |
| Mower and vacuum spare contacts (Husqvarna 587 12 51-01, Navimow kit) | horizontal entry | yes | undocumented [S] | no |
| Long-stroke battery probes (PTR 5082/L: 10 mm stroke, 8 mm working, 1.5–8 N) [S] | ≈ ±3.5 mm [A] | yes, gold over brass / CuBe | yes, ≈ €25–40 for two [A] | second choice: side loads when the lid slides under them (Mill-Max warns about bent plungers [S]), corrosion |
| Magnetic pogo connectors (Promax 2-pin IP67, Mill-Max Maxnetic) | 0.9 mm stroke, capture of a few mm [S] | yes | yes | no: ±13–24 mm of docking scatter |
| Qi multi-coil transmitter (TI bq500410A) | 2.5–5 mm between coils [S] | no | yes | no: the lid alone uses up the gap |
| **Long-range wireless pair 24 V → 5 V** (PMD Way "Long range 5V 5A", formerly DFRobot FIT0702) | coils 8 to 22.7 mm apart: **+5.0 / −9.7 mm** [C] | **no** | **yes, $39.09** [S] | **chosen** |
| Solar panel on the lid (Voltaic P124, 1.2 W) | — | no | yes | supplement only: shaded under the roof when docked [A] |
| Swing-arm contact on a spring | ±10 mm [A] | yes | no (DIY) | no |

Vendor figures of the chosen pair [S]: 24 V DC input; 5 V output "at up to 5 A"; current versus coil distance 5 A at 8 mm,
4 A at 10, 3 A at 12, 2.5 A at 15, 1.5 A at 18 and 20 (the page writes "1.5mA", read as 1.5 A), 0.8 A at 25, 0.6 A at 30,
0.2 A at 40 mm; "at least 8mm apart"; coils ID 70 / OD 88 × 1.3 mm (DFRobot gives OD 83 for the receiver); transmitter
board 28 × 17 mm, receiver board 64 × 25 × 16 mm; "Do not inversely connect the input power supply", "Do not short-circuit
the output", "Do not place any large metal objects near the coil". Not published: offset tolerance, standby current,
frequency, output regulation, how the wires connect.

Offset estimate [C, `cad/coupling.py`]: each coil reduced to one loop at its mean radius, mutual inductance by the
Neumann integral; an offset pair is worth the aligned pair with the same mutual inductance, read in the vendor table. With
the docking scatter assumed at ±20 mm along and ±15 mm across (25 mm at the worst corner) [A]: **2.82 A centered and
0.96 A at the worst corner** at the nominal 13 mm, **0.5 A needed** (board about 0.25 A on average and the 0.1 A charge;
the Wi-Fi peaks above it come from the cell through the power path); 0.5 A up to 22.7 mm, so a height window of
**+5.0 / −9.7 mm** (robot higher: the vendor's 8 mm minimum; lower: the current); at the nominal height the pair accepts
up to 34 mm off center. This is an estimate: the bench test of the README decides (output at 25–28 mm of offset).

Why it is simpler and more reliable: nothing to cut or bend, nothing touches (no wear, no cleaning, no ramp), nothing
conducts in the rain, and the lid has no hole at all, which is what makes the screwless closure possible (section 3).
The M6 rods and the roof bridge of the earlier designs are kept for a coarse setting (one turn = 1 mm, ±1 mm is plenty).

What it costs and what to watch [A unless stated]: about €30 more than the blades (€125–155 in all against €95–125:
module, 24 V adapter, two ferrite sheets); a 24 V adapter instead of the 5 V charger; the enclosure grows to 111 × 129 mm (inside 92 × 110 mm for the
Ø88 coil) [C]; losses of a few hundred mW in the receiver board while docked (in the shade); the transmitter's idle draw
when the robot is away is unknown; metal near the coils (M6 nuts kept 10 mm outside the winding [C], the cell under a
ferrite sheet); the 2.4 GHz antenna kept 22.8 mm from the receiver coil [C] (Espressif asks for a metal-free keep-out
zone around the antenna [S]); the garage roof's material (a metal roof 9 cm above the transmitter would absorb part of
the field). The 18650's steel can lies under the receiver ferrite, 2.6 mm below it [C].

## 3. Screwless enclosure, TPU seal

A solid TPU cord cannot replace the silicone cord under clips: TPU 95A is about 44 MPa against about 2.5 MPa for a 50 Shore
A silicone (Gent's relation from the hardness) [C], so the same 25 % squeeze over the 0.44 m of seal would need about
18 times the force of the six screws. The TPU therefore works as **lips that bend**, and the seal is **radial**:

- the lid is a **cap**: its 15.2 mm skirt surrounds a 1.5 mm **spigot** at the top of the base walls; the lid rests on the
  rim, the skirt sheds the rain below the joint [C];
- the **TPU 95A ring** (V section, printed heel down, as fitted) sits on a **ledge** of the spigot: its inner lip presses the
  spigot by 0.48 mm, its outer lip the skirt by 0.50 mm, about 0.09 N per mm each; with ±0.25 mm of print tolerance each lip
  stays in contact and bends at most 9.4 % [C]; pushing the lid on takes about 11 N with silicone grease (up to 44 N dry
  with a stiff TPU) [C];
- the seal force stays **inside the walls**: the two **snap arms** of the base (one on each end wall, catch 0.9 mm, strain
  1.19 %, about 9 N to press a nose in through its window [C]) only keep the lid down;
- the **ePTFE vent becomes mandatory**: a sealed box warmed by 50 K would push on the lid with about 17 kPa, some 190 N
  over 98 × 116 mm [C], more than the clips are meant to hold;
- the arms are on the bonded base, but their strain stays below 2 % and nothing loads them in service; the windows are
  bridges in the lid print, the nose overhang is 0.9 mm (the rest of the nose is chamfered at 45°).

Screws left: **none in the enclosure**. The coil mount keeps the two M6 rods with their nuts, which set the height; its cap
is clamped by the same nuts.

Cables and connections: every joint, with the ones to solder, is listed in the assembly plan
([ASSEMBLY.md, joint list](../hardware/luba-esp32-dock/ASSEMBLY.md#joint-list)):
24 V adapter → Schottky diode → 3 m cable → PG7 gland → transmitter board; receiver coil → receiver board → two 0.5 mm²
leads (150 mm, slack coiled) with the TVS soldered across them → USB-C male screw-terminal adapter → native USB-C of the
board; 18650 holder → JST PH 2.0 → battery socket; FPC antenna → u.FL. The lid comes away with the whole receiver once
the USB-C adapter is unplugged.

## 4. Generator

`cad/generate.py` was first split by responsibility (pure move, outputs identical byte for byte, commit `e3732ecb`), then
the design changed: `enclosure.py` (base with spigot, ledge and snap arms, cap lid, TPU ring, shim, vent), `electronics.py`
(board, holder, antenna, receiver under the lid, leads), `coil_mount.py` (housing, cap, transmitter stack, gland, roof
bridge), `coupling.py` (coil estimate), `placement.py`, `checks.py`, `report.py`, `viewer_data.py`. The blade mechanics,
the knee scan, the plates and the ramp are gone. New blocking checks (each one was pushed past its limit and failed):
lip contact and strain with the print tolerance, ledge and skirt clearances, snap arm strain, room and position, skirt
clear of the vent, coil inside the cavity, receiver against the electronics, holder under the ferrite, antenna distance
to the coil, current at the worst offset, height window on each side, housing clear of the lid at the top of the window,
nuts clear of the coil, transmitter board under the cap, robot backing in under the housing, roof clearance, rod travel,
camera gap.

## 5. Open points (TO CHECK)

1. Docking scatter on site (5 dockings): height, along, across. The coupling check assumes ±20 / ±15 mm.
2. The module pair on the bench: 5 V output under 0.5 A at 13 mm and 25–28 mm off center, then at 8 and 22 mm; no-load output
   voltage (≤ 5.5 V); transmitter idle current with no receiver; temperatures after 30 min at 0.5 A (receiver board,
   ferrite, a cell placed under it); how the wires connect (screw terminals, connector or solder pads).
3. Wi-Fi RSSI and the robot's Bluetooth link with the transmitter on and off; RTK FIX layer of a signal survey before and after.
4. Receiver coil OD (83 or 88 mm), board sizes; the 18650 holder and the USB-C adapter bought.
5. TPU ring once printed: lip interference measured with a caliper, push-on force, shower test with a paper towel inside;
   lid and base shrinkage (ASA); clip release with a pen tip.
6. Garage roof material and real clearance above the lid (`ROOF_Z`).
7. Free PSRAM with `CONFIG_SPIRAM_ECC_ENABLE` (85 °C rating), and the summer temperature inside the enclosure.

## Sources

- Olimex ESP32-S3-DevKit-LiPo: [product page](https://www.olimex.com/Products/IoT/ESP32-S3/ESP32-S3-DevKit-LiPo/), [Rev B hardware](https://github.com/OLIMEX/ESP32-S3-DevKit-LiPo/tree/main/HARDWARE)
- [ESP32-S3-WROOM-1/1U datasheet](https://documentation.espressif.com/esp32-s3-wroom-1_wroom-1u_datasheet_en.pdf) (temperature ratings, PSRAM ECC)
- [ESP32-C5 coexistence](https://docs.espressif.com/projects/esp-idf/en/latest/esp32c5/api-guides/coexist.html), [ESP32-C6 without PSRAM](https://esp32.com/viewtopic.php?p=114209), [Pi Zero 2 W consumption](https://www.cnx-software.com/2021/12/09/raspberry-pi-zero-2-w-power-consumption/)
- Boards: [FeatherS3 schematics](https://github.com/UnexpectedMaker/esp32s3/tree/main/series_d/schematics), [FireBeetle 2 ESP32-S3-U](https://wiki.dfrobot.com/dfr0975-u/), [XIAO ESP32S3](https://www.seeedstudio.com/XIAO-ESP32S3-p-5627.html), [T-Energy-S3](https://github.com/Xinyuan-LilyGO/T-Energy-S3)
- [LUBA 2 AWD manual V2.0](https://cdn.shopify.com/s/files/1/0679/5981/6499/files/Luba_2_AWD_Series_User_Manual_V2.0_EN.pdf) (mowing and charging times, rear USB port for troubleshooting only)
- Wireless pair: [PMD Way long range 5V 5A](https://pmdway.com/products/long-range-5v-5a-wireless-inductive-charging-power-modules), [DFRobot FIT0702](https://www.dfrobot.com/product-2086.html) (discontinued), [TI bq500410A](https://ti.com/product/BQ500410A)
- Contacts: [PTR 5082/L](https://ptr.ptr-hartmann.com/en/testing-technology/test-probes/battery-probes/series-5082l/), [Mill-Max pogo pin FAQ](https://www.mill-max.com/engineering-notebooks/spring-loaded-pogo-pins-connectors/faqs), [Promax magnetic 2-pin](https://promaxpogopin.com/magnetic-cable-connectors/usb-c-to-2-pin/), [Conductix Nano+](https://www.conductix.ch/en/ch/charging-solutions/charging-systems/charging-contacts/nano-charging-contact-series)
- [Espressif PCB layout (antenna keep-out)](https://docs.espressif.com/projects/esp-hardware-design-guidelines/en/latest/esp32s3/pcb-layout-design.html)
