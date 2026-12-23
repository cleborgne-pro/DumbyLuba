# ESP32 on board the LUBA 2 AWD, charged without contact at the base

A sealed enclosure is **bonded** to the deck of the LUBA 2, just behind the camera. It holds an
ESP32 and an 18650 battery. Its lid is a **cap closed without screws**: a printed **TPU ring with
two lips** seals it and **two snap arms** of the base hold it. A long-range **receiver coil** is
bonded under the lid; the **transmitter coil** lies in a housing hung under the garage roof by two
M6 rods. When the robot backs into the station, the two coils end up 13 mm apart and the
receiver's 5 V reaches the board through a USB-C plug. Nothing touches, nothing is exposed, and
no part is cut or bent by hand.

Design record (board choice, charging options, closure, decision of 2026-11-18):
[docs/ESP32_ENCLOSURE_REVIEW.md](../../docs/ESP32_ENCLOSURE_REVIEW.md). It replaces the spring
blades of [docs/CONTACT_CHARGING_DESIGN.md](../../docs/CONTACT_CHARGING_DESIGN.md) (last model with
the blades: commit `e3732ecb`). **Nothing has been built or measured yet.** Building it, step by step
(measurements, every joint and the soldering, bench tests, assembly, installation):
[ASSEMBLY.md](ASSEMBLY.md).

![Overview](images/01_overview.png)

| Docked | Exploded view |
|---|---|
| ![Enclosure docked](images/02_enclosure_docked.png) | ![Exploded view](images/03_exploded_view.png) |

| Docked: section through both coils | Approach: the lid passes under the housing |
|---|---|
| ![Wireless charging](images/04_wireless_charging.png) | ![Approach](images/05_side_approach.png) |

| Seal: TPU ring between the spigot and the skirt | Snap arm in its window |
|---|---|
| ![Seal detail](images/06_seal_detail.png) | ![Snap arm](images/07_snap_arm.png) |

| Electronics and wiring |
|---|
| ![Wiring](images/08_wiring.png) |

The images are screenshots of the viewer, retaken with `cad/render_images.py` (see
[Regenerating after measuring](#regenerating-after-measuring)).

## Interactive 3D model (suited to the Galaxy Z Fold 8)

Open [`viewer/luba-esp32-dock.html`](viewer/luba-esp32-dock.html) in Chrome or Samsung
Internet: the model is embedded in the file, so just copy it to the phone (three.js is
loaded from the CDN, so a connection is required when opening it).

- **Cover screen, or inner screen held in portrait**: the model fills the top and the
  controls sit in a panel at the bottom. Tapping the grip collapses or expands the panel;
  dragging it sets its height.
- **Inner screen in landscape**: panel on the right.
- **Flex mode** (phone half folded, horizontal fold): the model shows above the fold and
  the controls below it.
- Gestures: one finger to rotate, two fingers to zoom and pan. Tapping a part opens its
  card (role, dimensions, STL file), with "Center" and "Isolate". 46 px touch buttons, a
  full-screen button.
- **Three modes**: *On the robot*, *Enclosure* alone, *+ Coil mount*.
- Progressive **exploded view** (0–100% slider). **Section** across or lengthwise, at an
  adjustable position, with hatched cut faces.
- Commented and annotated **details**, browsed with ‹ ›: seal, snap arms, wireless
  charging, electronics and wiring, coil mount, placement on the LUBA 2.
- *Docking* tab (the robot backing in under the housing) and *Dimensions* tab (generator
  report: lips, clips, currents, height window, clearances).

URL parameters open a specific view, for example
`luba-esp32-dock.html#detail=2` (section through both coils) or
`#mode=boitier&explode=1&notes=1` (annotated exploded view).

## Chosen design and why

1. **Wireless, long range.** A 24 V → 5 V module pair with Ø88 mm coils (PMD Way "Long range
   5V 5A", formerly DFRobot FIT0702): 2.5 A at 15 mm, 0.6 A at 30 mm, coils at least 8 mm
   apart (vendor figures). The Qi set dropped on 2026-10-27 only worked between 2 and 8 mm.
2. **Height window +5.0 / −9.7 mm** instead of ±2.5 mm with the blades. The coils are 13 mm
   apart when docked (8.6 mm of air between the lid and the housing). Robot higher: the
   vendor's 8 mm minimum; lower: the generator keeps 0.5 A up to 22.7 mm.
3. **Position tolerance.** The check assumes ±20 mm along and ±15 mm across (25 mm at the
   worst corner, TO MEASURE): about **0.96 A** there, 2.8 A centered, 0.5 A needed; at the
   nominal height up to 34 mm off center is still enough. These currents are an estimate
   (`cad/coupling.py`: each coil reduced to one loop, Neumann integral, vendor table): the
   [bench test](ASSEMBLY.md#4-bench-test-of-the-wireless-pair) decides.
4. **Nothing exposed.** No bare contact under 5 V in the rain, no wear, no cleaning, no ramp,
   no millimetre setting: one turn of a rod nut = 1 mm, ±1 mm is plenty.
5. **Cap lid without screws.** The 15.2 mm skirt of the lid surrounds a 1.5 mm spigot at the
   top of the base walls and sheds the rain below the joint; the lid rests on the rim.
6. **TPU seal ring with two lips** (V section, TPU 95A, printed as it is fitted). It sits on a
   ledge of the spigot: the inner lip presses the spigot by 0.48 mm, the outer lip the skirt
   by 0.50 mm, about 0.09 N per mm each. With ±0.25 mm of print tolerance both lips stay in
   contact and bend at most 9.4 %. A solid TPU cord would not do: TPU 95A is about 18 times
   stiffer than the silicone cord it replaces, so only bending lips seal with a force that
   clips can take. About 11 N to push the lid on with silicone grease.
7. **Two snap arms, no screws.** The seal force stays inside the walls (radial seal), so the
   arms only keep the lid down. One arm on each end wall of the base hooks into a window of
   the skirt (0.9 mm catch, 1.19 % strain). To open, press both noses in through the windows
   (about 9 N each, a pen tip does it) and lift.
8. **Vent mandatory.** Warmed by 50 K, a sealed box would push on the lid with about 190 N.
   The adhesive ePTFE vent on the rear wall keeps the pressure equal and limits condensation.
9. **Electrical path and protections.** Mains → 24 V adapter → Schottky 1N5822 (a reversed
   adapter destroys the transmitter) → 3 m cable → transmitter board → coils → receiver
   board → two 0.5 mm² leads with a **TVS P6KE6.8A** soldered across them → **USB-C male
   adapter** in the board's native USB socket → the board's own 1N5819. The Mammotion station
   is never tapped. Detail of every link: [Wiring and connections](#wiring-and-connections).
10. **The whole receiver comes away with the lid.** Coil, ferrite sheet and receiver board are
    bonded under the lid; unplug the USB-C adapter and the lid is free. The USB-UART socket
    stays free for flashing; routine updates go over Wi-Fi.
11. **Antenna and metal.** The FPC antenna is bonded inside the −y end wall, 22.8 mm from the
    receiver coil; a ferrite sheet behind each coil keeps the field away from the board and the
    cell (2.6 mm under it); the captive M6 nuts are 10 mm outside the transmitter winding.
12. **Placement.** About 15 mm behind the camera, offset sideways to keep the rain sensor clear;
    the lid top stays 12 mm below the top of the camera. The LUBA 2 docks in reverse: the
    camera never passes under the housing, only the enclosure does.

**Board: still the Olimex ESP32-S3-DevKit-Lipo-EA** (ESP32-S3-WROOM-1U N8R8, u.FL, two USB-C,
Li-ion charger). It charges at 100 mA, has no cell protection and its module is rated 65 °C
(85 °C with the PSRAM ECC): see the [review](../../docs/ESP32_ENCLOSURE_REVIEW.md#1-is-the-esp32-still-the-right-choice)
for the figures and the answers (protected cell, R4 at 3.3 kΩ if the charge does not keep up).

## Shopping list

Prices are rough figures. Check them at the time of purchase.

| Qty | Item | Note | ≈ Price |
|---:|---|---|---:|
| 1 | **Olimex ESP32-S3-DevKit-Lipo-EA** (SKU 106011) | [Olimex](https://www.olimex.com/Products/IoT/ESP32-S3/ESP32-S3-DevKit-LiPo/), €7.95 in November 2026. Take the **-EA** version (external antenna) | €8 |
| 1 | **Long-range wireless power pair 24 V → 5 V**, coils Ø88 mm | [PMD Way "Long range 5V 5A"](https://pmdway.com/products/long-range-5v-5a-wireless-inductive-charging-power-modules) ($39.09). Same pair formerly sold as DFRobot FIT0702. Check how its wires connect (screw terminals, connector or pads) | €37 |
| 1 | **24 V DC adapter, ≥ 1 A**, barrel 5.5/2.1 mm centre positive | Plugged into the protected outdoor socket | €10–15 |
| 1 | **DC barrel female to screw-terminal adapter** + **IP65 junction box** with a cable gland | Garage end | €5–8 |
| 2 | **Schottky diode 1N5822** (3 A, one spare) + 2 **lever connectors** (2-way) | In series on the + at the garage end | €2 |
| 2 | **Flexible ferrite sheet**, self-adhesive, ≥ 90 × 90 × 0.3–0.5 mm | Behind each coil, cut to a Ø88 disc | €6–10 |
| 1 | **1 × 18650 holder with leads and a JST plug** (2-pin, 2.0 mm pitch), taking a ~70 mm protected cell | About 78 × 21 × 20 mm; measure it and adjust `HOLDER_*` if it differs. **Check the polarity with a multimeter** before plugging it in | €2–4 |
| 1 | **Protected 18650 Li-ion cell 3,400–3,500 mAh** (about 69–70 mm long) | **Mandatory**: the board has no battery protection | €6–10 |
| 1 | **Flexible (FPC) 2.4 GHz antenna with a u.FL cable**, 40–50 × 8–10 mm, cable 10–15 cm | Self-adhesive, bonded inside the end wall; plug u.FL (IPEX MHF1) | €3–6 |
| 1 | **USB-C male to screw-terminal board** | Must fit about 24 × 15 × 9 mm (tongue included) | €2–5 |
| 2 | **TVS P6KE6.8A** (axial, one spare) | Soldered across the receiver leads at the adapter, band on VBUS. 5.8 V stand-off; not a P6KE68A or P6KE62A (68 / 62 V) | €1 |
| 1 m | **Silicone wire 0.5 mm², red and black** + 0.5 mm² **ferrules** | Receiver leads (2 × 150 mm) | €3 |
| 3 m | **Outdoor flexible cable 2 × 0.75 mm²** (H05RN-F) | Adapter to the coil housing | €5–8 |
| 1 | **PG7** nylon cable gland, IP68 (cable 3–6.5 mm) | In the housing cap | €1 |
| 1 m | **Stainless A2 M6 threaded rod** | 2 pieces of **79 mm** (computed length, cut with a hacksaw) | €4 |
| 10 + 6 | **Stainless M6 nuts** + **stainless M6 washers** | Per rod: 1 captive nut in the housing lug, 1 nut + washer on the cap, 1 nut + washer under the bridge, 2 nuts + washer on top | €3 |
| 1 | **3M VHB tape**, outdoor conformable (e.g. 5952 or 4991), 25 mm wide | Enclosure on the deck, bridge under the roof | €8–12 |
| 1 | Thin double-sided tape + 1 mm double-sided foam tape | Coils on the lid and the housing floor, boards on the ferrite, battery holder | €3 |
| 1 | **Silicone grease** | On the lips of the TPU ring | €4 |
| 1 | **Adhesive ePTFE vent Ø10–12 mm**, IP67 | **Mandatory**, over the Ø4 hole of the rear wall | €2 |
| 1 | 1 g silica gel sachet | Inside the enclosure | — |
| ~350 g | **ASA filament**, light colour (UV resistant; PETG otherwise) | Base, lid, housing, cap, bridge | €9 |
| ~10 g | **TPU 95A filament** | Seal ring | €1 |

Total: about **€125–155**. The pair is the only part from a single vendor: buy it first and
run the [bench test](ASSEMBLY.md#4-bench-test-of-the-wireless-pair) before printing anything.
Tools and consumables for the wiring and the soldering:
[ASSEMBLY.md](ASSEMBLY.md#2-tools-and-consumables).

## Parts to print (`stl/`, already oriented for printing)

| File | Dimensions | Printing notes |
|---|---|---|
| `01_enclosure_base.stl` | 104.8 × 125.7 × 29 mm | ASA, flat bottom on the bed (the bonded face). **4 perimeters, solid walls**. Spigot, ledge (45° underneath), the two snap arms, the board cradle and the battery plinth print without supports; the nose of each arm overhangs 0.9 mm |
| `02_enclosure_lid.stl` | 110.7 × 128.7 × 18.2 mm | ASA, top face on the bed, skirt up. The two windows are bridges; locating recess of the receiver coil on top |
| `03_coil_housing.stl` | 97 × 136 × 20 mm | ASA, floor on the bed (1.5 mm floor under the coil). Captive M6 nut pockets in the lugs, weep hole |
| `04_housing_cap.stl` | 97 × 136 × 5 mm | ASA, flat face on the bed, tongue up; Ø12.5 hole for the PG7 gland |
| `05_roof_bridge.stl` | 56 × 140 × 50 mm | ASA, bonding plate on the bed, bridged crossbar |
| `06_deck_shim.stl` | depends on the crown | **Only if the deck is crowned** (`DECK_R` > 0, see [Measure on site](ASSEMBLY.md#0-measure-on-site)): flat face on the bed |
| `07_seal_ring_tpu.stl` | 106.9 × 124.9 × 3.9 mm | **TPU 95A**, heel on the bed (the V opens upwards, as fitted), slow (15–25 mm/s), 0.2 mm layers, 2 perimeters for the 0.8 mm lips, no supports |

ASA at about 250 °C in a closed enclosure (or PETG at about 235 °C), 0.2 mm layers. No metal-
or carbon-filled filament anywhere near the coils. On the base (spigot face) and on the lid
(inside of the skirt) the lips seal against vertical walls: place the seam at a corner
(aligned seam, or scarf seam if the slicer has it).

## Wiring and connections

```
 Protected outdoor socket
   └─ 24 V adapter (≥ 1 A) ─ barrel ─┐  IP65 box at the socket
                                     ├─ + ─ 1N5822 ─▶|─ brown (+) ─┐
                                     └─ − ─────────────── blue (−) ─┤  3 m, 2 × 0.75 mm²
 Coil housing under the roof                                        │  PG7 gland in the cap
   transmitter board, 24 V in ◀─────────────────────────────────────┘
   └─ transmitter coil Ø88 on the floor, ferrite over it
                 ~ 13 mm between the coils (8.6 mm of air above the lid) ~
 Enclosure on the robot (lid)
   receiver coil Ø88 in the lid recess, ferrite under it
   └─ receiver board ─ 5 V out ─ red (+) / black (−), 0.5 mm², 150 mm (slack coiled)
        └─ TVS P6KE6.8A soldered across the leads (band on +) ─ USB-C male screw-terminal adapter
 Enclosure on the robot (base)
        └─ native USB-C of the Olimex board ─ 1N5819 ─ +5V rail ─ BL4054B ─ JST PH 2.0 ─ protected 18650
                                                      └─ ESP32-S3-WROOM-1U ─ u.FL ─ FPC antenna (−y wall)
```

Every joint (garage end G, transmitter T, receiver R, USB-C adapter U, battery B, antenna A),
with its conductor, its termination, the ones to solder and its check:
[ASSEMBLY.md, joint list](ASSEMBLY.md#joint-list).

## Building it

The step-by-step plan is in [ASSEMBLY.md](ASSEMBLY.md): the measurements on site and the checks of
the parts received (both before printing), the tools, every joint with the ones to solder, the
bench test of the wireless pair, the garage end, the coil housing, the lid and the base, a full test
on the bench, the installation and the commissioning checks. In short:

- **Soldered**: the TVS across the two receiver leads (always); depending on the parts received,
  the transmitter input (pigtails or splices onto the 24 V cable), the receiver output (leads on
  pads or splices) and the battery plug (holder with bare leads). Nothing on the Olimex board for
  the first assembly: headers unsoldered, no jumper to close; R4 only later if the charge does not
  keep up.
- **Checked with the multimeter** before each power-up: brown positive on the cable (a reversed
  supply destroys the transmitter), the TVS band on VBUS (diode test), 4.9–5.3 V at the USB-C
  adapter before it goes into the board, + on + at the battery plug.
- **Bench test of the pair before printing**: at least 4.8 V under 0.5 A at 13 mm, 25 mm off
  center, and at most 5.5 V with no load.

## Power budget (estimate, to be confirmed by measurement)

- ESP32-S3 with Wi-Fi without power saving and BLE connected, on a 3,400–3,500 mAh protected
  18650: about **22–29 h of runtime** (estimate, not measured).
- Charging at about **100 mA**: the LUBA 2 mows about 180 min and charges about 150 min per
  cycle, so each cycle costs the cell 50–200 mAh more than the base gives back; the nights at the
  base make up for it. If the level drifts down from one day to the next, replace R4 (10 kΩ) by
  3.3 kΩ on the board (about 300 mA; the receiver gives 0.96 A even 25 mm off center).
- Receiver: **2.8 A** centered at 13 mm and **0.96 A** at the worst assumed offset (estimate);
  the board needs about 0.25 A on average plus the 0.1 A charge, the Wi-Fi peaks above that come
  from the cell (power path).
- Transmitter: its idle draw with the robot away is not published: measure it
  ([assembly plan, step 4](ASSEMBLY.md#4-bench-test-of-the-wireless-pair)). If it is high, put
  the adapter on a timer or a smart socket matching the mowing schedule.
- Heat in the box: the losses of the receiver board while docked (a few hundred mW, in the shade
  of the roof; to measure), plus the linear charger (about 0.1 W).

## Points to watch

- **Docking.** Far more tolerant than the blades, but measure it once
  ([assembly plan, step 0](ASSEMBLY.md#0-measure-on-site)). If the station moves, check
  `vin_present` again; adjust the housing by one or two turns if needed.
- **Metal near the coils.** Nothing metallic on the lid or in the housing besides the parts of
  the model. If the garage roof is metal, add it to the
  [bench test](ASSEMBLY.md#4-bench-test-of-the-wireless-pair) and check the output at the dock.
- **Radio.** The coils work at a low frequency, far from 2.4 GHz, but compare the RSSI, the
  Bluetooth link and the RTK FIX with the transmitter on and off.
- **Temperature.** A Li-ion battery must only be charged between 0 and 45 °C: here it charges
  docked, in the shade. The ESP32-S3-WROOM-1U N8R8 module is rated **65 °C ambient** (85 °C with
  the PSRAM ECC, see the review): print in **light-coloured** ASA and watch the internal
  temperature in summer.
- **Sealing.** Two TPU lips, the skirt in front of the joint, the vent at the bottom of the rear
  wall. A well-printed part withstands rain and sprinklers (close to IP65); it is **not** a
  certified IP67. Do the [shower test](ASSEMBLY.md#5-print-dry-fit-seal-and-clip-tests) before the
  first use, re-grease the lips when the lid has been open, reprint the ring if a lip is torn. Do
  not aim a high-pressure jet at the enclosure.
- **Clips.** Press both noses at once; an arm that whitens at its root is to be watched (its strain
  is 1.19 %, ASA takes 2 %).
- **Robot.** Drill nothing: this preserves the warranty and the sealing of the LUBA. The manual
  says not to put anything *on* the garage: the bridge is bonded *underneath*.
- **Approximate dimensions.** The robot, station and garage are mock-ups. Measure on site the top
  of the deck (`DECK_Z`), the rear and the top of the camera (`CAM_X0`, `CAM_TOP`), the underside
  of the roof (`ROOF_Z`) and the rain sensor, then regenerate. The model needs **at least
  103 mm** between the lid and the roof.
- **Board details to check on the board received**: component heights (the model assumes up to
  4 mm above and 2 mm below the PCB), the u.FL corner, the place of the two USB-C sockets and of
  the battery socket; adjust `COMP_*`, `UFL_X`, `USB_DX` and `BAT_JST_Y` in `cad/params.py`.
- **Module details to check**: receiver coil OD (83 or 88 mm), board sizes (`RX_BOARD`,
  `TX_BOARD`), how the wires connect ([assembly plan, step 1](ASSEMBLY.md#1-check-the-parts-received)).
  The full list of open points is in the
  [review](../../docs/ESP32_ENCLOSURE_REVIEW.md#5-open-points-to-check).

## Regenerating after measuring

```sh
python3 -m venv "$TMPDIR/cadvenv"
"$TMPDIR/cadvenv/bin/pip" install -r hardware/luba-esp32-dock/cad/requirements.txt
"$TMPDIR/cadvenv/bin/python" -I hardware/luba-esp32-dock/cad/generate.py
```

The parameters are in `cad/params.py`; `cad/generate.py` rewrites `stl/` and
`viewer/luba-esp32-dock.html`, prints the dimension report and returns an error code if a
check fails:

- seal ring: each lip still in contact with −0.25 mm of print tolerance and bent at most 10 %
  with +0.25 mm, ledge under the whole heel and 0.3 mm from the skirt, lips below the spigot
  chamfer and the lid;
- snap arms: strain at most 2 %, room behind each arm to pass the skirt, 0.5 mm from the skirt,
  nose under the ledge chamfer, skirt clear of the vent;
- enclosure: lid, ring and base against each other, vent hole open (outside and inside), every
  electronic part, lead, envelope (board components, u.FL plug, flashing plug) and the receiver
  against the base, the lid and each other, receiver coil inside the cavity, battery holder under
  the ferrite, antenna 20 mm from the coil and the cell, u.FL route length, board snap arms;
- coils: 0.5 A at the nominal distance at the worst corner of the docking scatter, at least 3 mm
  of height window on each side, housing at least 1 mm above the lid at the top of the window;
- coil mount: captive nuts 10 mm outside the coil, transmitter board under the cap, robot raised
  to the top of the window backing in under the housing, roof clearance, rod travel, camera and
  rain sensor gaps, lid 3 mm under the camera top.

To retake the eight images (Google Chrome installed, connection needed for three.js):

```sh
"$TMPDIR/cadvenv/bin/python" -I hardware/luba-esp32-dock/cad/render_images.py
```

## Sources

- [LUBA 2 AWD manual (product view, reverse docking, garage)](https://robotlawnmowers.com.au/wp-content/uploads/2024/02/Luba_2_AWD_Series_User_Manual_V1.0_EN.pdf), [manual V2.0](https://cdn.shopify.com/s/files/1/0679/5981/6499/files/Luba_2_AWD_Series_User_Manual_V2.0_EN.pdf)
- [LUBA 2 AWD dimensions 690 × 513 × 273 mm](https://support.mammotion.com/portal/en/kb/articles/luba-2-awd-series-specifications)
- [Olimex ESP32-S3-DevKit-Lipo (product page)](https://www.olimex.com/Products/IoT/ESP32-S3/ESP32-S3-DevKit-Lipo/), [hardware repository (Rev B)](https://github.com/OLIMEX/ESP32-S3-DevKit-LiPo)
- [PMD Way long-range wireless pair](https://pmdway.com/products/long-range-5v-5a-wireless-inductive-charging-power-modules), [DFRobot FIT0702](https://www.dfrobot.com/product-2086.html) (discontinued)
- [Mammotion garage (outer dimensions)](https://www.amazon.com/Mammotion-Garage-LUBA-Robotic-Mowers/dp/B0C99CFPHM)
- Design record with the comparison, the figures and the formulas: [docs/ESP32_ENCLOSURE_REVIEW.md](../../docs/ESP32_ENCLOSURE_REVIEW.md)
