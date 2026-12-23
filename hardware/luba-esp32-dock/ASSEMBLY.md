# Assembly plan: wireless charging, wiring and soldering

How to build the enclosure described in the [README](README.md), in order: what to measure and check first,
every joint of the charging chain from the outdoor socket to the 18650 (and which ones to solder), the bench tests,
the assembly, the installation and the commissioning checks. **Nothing has been built yet**: this plan follows the
model (`cad/`, generator report) and the vendor data. The points still marked **TO CHECK** are settled when the parts
arrive ([step 1](#1-check-the-parts-received)).

Each step ends with a pass criterion: do not go on until it passes.

| # | Step | What it needs |
|---:|---|---|
| 0 | [Measure on site](#0-measure-on-site) | robot, station, tape measure; **before printing** |
| 1 | [Check the parts received](#1-check-the-parts-received) | caliper, multimeter |
| 2 | [Tools and consumables](#2-tools-and-consumables) | |
| 3 | [Joints and soldering](#3-joints-and-soldering) | reference for steps 4 to 11 |
| 4 | [Bench test of the wireless pair](#4-bench-test-of-the-wireless-pair) | 24 V adapter, diode, 10 Ω 5 W resistor; **before printing** |
| 5 | [Print, dry fit, seal and clip tests](#5-print-dry-fit-seal-and-clip-tests) | prints, TPU ring, vent |
| 6 | [Garage end](#6-garage-end) | joints G1 to G4 |
| 7 | [Coil housing and 24 V cable](#7-coil-housing-and-24-v-cable) | joints T0 to T2 |
| 8 | [Receiver on the lid](#8-receiver-on-the-lid) | joints R1, R2, U1 to U4 |
| 9 | [Board, battery and antenna in the base](#9-board-battery-and-antenna-in-the-base) | joints B1 to B3, A1; first flash |
| 10 | [Full test on the bench, then closing](#10-full-test-on-the-bench-then-closing) | everything but the bonding; joint U5 |
| 11 | [Installation](#11-installation) | VHB, 24 h of rest |
| 12 | [Commissioning checks](#12-commissioning-checks) | 5 dockings, signal survey |
| 13 | [Later: faster charge (R4)](#13-later-faster-charge-r4) | only if the level drifts down |

Conventions, in the axes of the model: **+x** is the arrow on the lid, towards the camera (battery holder side),
**−x** the rear wall with the vent, **+y** the end with the board's USB-C sockets, **−y** the antenna wall. Red and
brown are always +, black and blue always −.

```
 Outdoor socket (30 mA RCD)
  └─ 24 V adapter ─G1─ barrel-to-terminal adapter, IP65 box
                         + ─G2─ 1N5822 ─▶|─G3─ brown ──┐  3 m, 2 × 0.75 mm²
                         − ─────────────────G4─ blue ──┤  PG7 gland in the housing cap
 Coil housing under the roof                           │
  transmitter board ◀── T1 brown on + / T2 blue on − ──┘  (T0: pigtails first if the board has pads)
  └─ transmitter coil, vendor leads (C1 only if it comes loose)
                ~ 13 mm between the coils, 8.6 mm of air above the lid ~
 Lid
  receiver coil, vendor leads (C2 only if it comes loose) ─ receiver board
  └─ R1 red on + / R2 black on −, 0.5 mm², 150 mm ── U3/U4 TVS P6KE6.8A across the leads, band on red
       └─ U1 red in VBUS / U2 black in GND of the USB-C male adapter ─U5─ native USB-C of the board
 Base
  board ─ battery socket ─B3─ 2-pin 2.0 mm plug (B1/B2: pigtail if the holder has bare leads) ─ holder, protected 18650
  └─ u.FL ─A1─ FPC antenna on the −y wall
```

## 0. Measure on site

These values go into `cad/params.py`, then the generator checks the fit with them
([Regenerating after measuring](README.md#regenerating-after-measuring)).

1. **Docking scatter.** Stick masking tape on the deck behind the camera and a fixed mark under the garage roof. Dock 5
   times and note the deviations in height, along and across. The model accepts +5 / −9.7 mm in height and assumes
   ±20 mm along and ±15 mm across: `DOCK_DX`, `DOCK_DY`.
2. **Deck crown.** Lay a ruler across the deck where the enclosure goes and measure the gap h at the middle of a chord c
   (for example c = 130 mm). Above about 0.5 mm, set `DECK_R = c² / (8 h) + h / 2` and `DECK_CROWN_Y` (the y of the top):
   the generator then makes `06_deck_shim.stl`, a shim bonded between the deck and the enclosure.
3. **Heights.** Top of the deck behind the camera (`DECK_Z`), rear and top of the camera (`CAM_X0`, `CAM_TOP`), underside
   of the garage roof with the robot docked (`ROOF_Z`), place of the rain sensor (keep at least 30 mm around it). The
   model needs at least 103 mm between the lid and the roof.
4. **Roof material.** A metal roof about 9 cm above the transmitter absorbs part of the field: if so, add the metal
   sheet to the bench test (step 4, item 5).
5. **Socket and cable route.** A protected outdoor socket (30 mA RCD) where the 3 m cable reaches the garage roof. The
   adapter stays dry: a socket whose lid closes over the plug, or a weatherproof box. The cable runs out of reach of the
   mower and the trimmer.

**Pass:** values noted, `cad/params.py` updated, `cad/generate.py` ends with `Checks: OK`.

## 1. Check the parts received

| Part | Check | If it differs |
|---|---|---|
| Wireless pair | How the **transmitter input** and the **receiver output** connect: flying leads (colour, length, cross-section), solder pads or screw terminals. This sets joints T and R ([step 3](#which-joints-to-solder)). Polarity marks (+ / −, VIN / GND, red / black). Coils soldered to their boards. Receiver coil outer diameter (83 or 88 mm), board sizes | `RX_BOARD`, `TX_BOARD`, `RX_COIL_OD`, then regenerate |
| USB-C male to screw-terminal board | Terminal labels: VBUS (or V+, 5V) and GND (or G, −); CC, D+ and D− stay empty. A 0.5 mm² ferrule must fit a terminal. Envelope with the tongue ≤ 24 × 15 × 9 mm | `ADAPT` |
| TVS | Marking **P6KE6.8A**: 5.8 V stand-off, 6.45–7.14 V breakdown, band = cathode. Not a P6KE68A (68 V) or P6KE62A (62 V): they would protect nothing on 5 V. The P6KE series starts at 6.8 V (there is no P6KE6.2A) | — |
| 18650 holder | Fitted 2-pin 2.0 mm plug (JST PH type) that goes into the board's battery socket, or bare leads. Envelope 78 × 21 × 20 mm | Bare leads: joints B1, B2. Size: `HOLDER_*` |
| 18650 cell | **Protected** (about 69–70 mm long, a small board under the wrap at one end). 3.5–3.8 V on arrival; below 3.0 V, send it back | Unprotected: do not use it, the board has no protection |
| Olimex board | Which USB-C is the native one: Olimex calls it **USB-C JTAG/OTG**, the other one **USB-C UART** (CH340X). The model puts the receiver adapter in the socket on the battery side (+x). Marks next to the battery socket. Component heights, u.FL corner, socket places | `COMP_*`, `UFL_X`, `USB_DX`, `BAT_JST_Y` |
| 24 V adapter | 24 V DC, ≥ 1 A, barrel 5.5 / 2.1 mm, centre positive (the polarity symbol shows + on the centre). About 24–24.5 V with no load | — |
| 24 V cable | Outer diameter: the PG7 gland grips 3–6.5 mm, and H05RN-F 2 × 0.75 mm² measures 5.7–7.4 mm depending on the maker | Above 6.5 mm: a PG9 gland (4–8 mm) and `PG7_D = 15.2` (its thread) for the hole of the cap |

If the native socket is not on the battery side, use the socket on the battery side anyway. On the Rev B schematic
each USB-C socket feeds the 5 V rail through its own 1N5819, so the board runs and charges from either one. A flash
by cable (first flash, recovery) then needs the adapter unplugged, lid open; routine updates go over Wi-Fi.

**Pass:** every row checked, parameters updated and regenerated if a size differs.

## 2. Tools and consumables

Tools:

- Temperature-controlled soldering iron (60 W or more) with a 2–3 mm chisel tip; a fine tip, tweezers and a magnifier
  only for R4 (step 13).
- Hot-air gun for the heat-shrink sleeves: no flame near the enclosure or the cell.
- Wire stripper (0.25–1 mm²), side cutters, square ferrule crimper, 2.0–2.5 mm flat screwdriver for the terminals.
- Multimeter with DC volts, a current range (400 mA or 10 A), continuity and diode test. A second one makes step 4
  quicker.
- Helping hands or a small vise, caliper, ruler, contact or IR thermometer.

Consumables:

- Rosin-core solder 0.5–0.8 mm: Sn60Pb40 or Sn63Pb37 (iron at 320–350 °C) or lead-free SAC305 (350–380 °C). No-clean
  flux pen. Never acid (plumbing) flux: it corrodes copper.
- Isopropyl alcohol (99 % or more) and a brush: flux residues, degreasing before bonding.
- Heat-shrink: 2:1 polyolefin, Ø2.4 and Ø3.2 mm (0.5 mm² joints, TVS); 3:1 adhesive-lined, Ø4.8–6 mm (joints in
  the coil housing).
- Bootlace ferrules (DIN 46228) for 0.5 and 0.75 mm², and for the receiver leads if they are thinner (0.25–0.34 mm²).
- Neutral-cure silicone (alkoxy or oxime; not the acetoxy kind that smells of vinegar and corrodes copper), for strain
  relief on pads.
- 10 Ω 5 W resistor as the bench load (0.5 A at 5 V, 2.5 W: it gets hot, lay it on a tile), crocodile leads,
  non-metallic spacers 8, 13 and 22 mm thick (wood, plastic, printed blocks).
- Kapton tape, UV-resistant cable ties and adhesive tie mounts (cable under the roof).
- Only if the holder has bare leads: a 2-pin JST PH 2.0 pigtail, about 10 cm.

Safety:

- The cell stays **out of its holder** during every soldering job. Never solder on a cell or on a holder with a cell
  in it.
- The 24 V adapter stays unplugged while wiring; plug it in last, after the check of each step.
- The bench load and the receiver board get hot; ventilate the flux fumes.
- The receiver output must never be short-circuited (vendor warning): the TVS orientation check (step 8) and a lead
  route away from the snap arms and the skirt are what protect it.

## 3. Joints and soldering

### Joint list

| Joint | From → to | Conductor | Method | Polarity, orientation | Check |
|---|---|---|---|---|---|
| G1 | 24 V adapter → barrel-to-terminal adapter in the IP65 box | adapter cord | barrel plug | centre + | — |
| G2 | + screw terminal → anode of the 1N5822 | diode lead | screw terminal | **band (cathode) away from the adapter** | — |
| G3 | cathode of the 1N5822 → brown core | 0.75 mm² | 2-way lever connector | brown = + | brown at +23–24 V relative to blue; 0 V: diode or adapter reversed |
| G4 | − screw terminal → blue core | 0.75 mm² | ferrule, screw terminal | blue = − | — |
| T0 | transmitter input pads → pigtails, 100 mm | 0.5 mm² red and black | **solder**, only if the board has pads | red on + | continuity, no short |
| T1 | brown core → transmitter + (lead, pigtail or terminal) | 0.75 mm² | **solder** splice under adhesive heat-shrink; ferrule if the board has terminals | brown on + | +23–24 V on the brown core **before** joining |
| T2 | blue core → transmitter − | 0.75 mm² | as T1, 20 mm from T1 | blue on − | — |
| C1, C2 | coil → its board | vendor leads | as supplied; **solder** only if a coil comes loose | — | — |
| R1 | receiver output + → red lead | 0.5 mm², 150 mm | **solder** on the pad, or splice to the vendor lead; nothing if the vendor lead is long enough | red on + | continuity |
| R2 | receiver output − → black lead | 0.5 mm², 150 mm | as R1, 20 mm from R1 | black on − | no short with R1 |
| U3, U4 | TVS across the red and black leads, 10–15 mm behind their ferrules | TVS leads | **solder** (window joints), heat-shrink | **band on the red lead (VBUS)** | diode test (step 8) |
| U1 | red lead → VBUS terminal of the USB-C adapter | 0.5 mm² | ferrule, one conductor per terminal | VBUS | tug |
| U2 | black lead → GND terminal | 0.5 mm² | ferrule | GND | tug |
| U5 | USB-C adapter → native USB-C socket of the board | — | plug | — | VBUS 4.9–5.3 V before plugging |
| B1, B2 | holder leads → 2-pin JST PH pigtail | holder leads | **solder** splices, only if the holder has bare leads, cell out | red on + | polarity at the plug |
| B3 | holder plug → battery socket of the board | — | plug | **+ on +, checked with the multimeter** | — |
| A1 | FPC antenna → u.FL socket of the module | u.FL cable | snap on, straight down | — | — |

### Which joints to solder

Always: **U3 and U4**, the TVS. The others depend on the parts received:

- **Transmitter input.** Flying leads: splice each core onto its lead inside the housing (T1, T2). Solder pads: first
  solder 100 mm pigtails of 0.5 mm² on the pads (T0; a 0.75 mm² core is too stiff and draws too much heat for small
  pads), then splice the cores onto them. Screw terminals: ferrules, no soldering.
- **Receiver output.** Flying leads of at least 150 mm and 0.25 mm²: keep them (cut to 150 mm) and crimp the ferrules
  at their ends. Shorter or thinner: splice the 0.5 mm² leads onto them next to the receiver board (R1, R2). Solder pads:
  solder the 0.5 mm² leads on the pads. Screw terminals: ferrules.
- **Holder.** Plug fitted: nothing to solder. Bare leads: splice the JST PH pigtail (B1, B2).
- **Coils.** Normally soldered to their boards: leave their leads as supplied, the coil is tuned with its board. A coil
  that comes loose goes to the coil pads of its board (C1, C2): scrape or burn the enamel off the wire ends with a hot
  tinned tip until the copper takes the solder.

Nothing is soldered on the Olimex board for the first assembly. Its headers stay unsoldered (the board clips into the
cradle), and the Rev B schematic wires the battery and 5 V sense dividers straight to GPIO 6 and GPIO 5: there is no
jumper to close. Step 9 checks both readings. The antenna snaps on, and the garage end uses screw terminals and a
lever connector.

### Soldering

1. **Before each joint**: slide the heat-shrink sleeve on first. The cell is out of its holder and nothing is powered.
2. **Inline splice** (two stranded wires): strip 8–10 mm, cross the strands and wrap each wire around the other
   (lineman splice). Heat the joint with the tip and feed the solder on the other side until it wicks through the
   strands. Stop before it runs under the insulation: a stiff zone breaks under vibration. Let it cool without moving it.
   Shrink the sleeve centred on the joint, overlapping the insulation by at least 5 mm on each side. Keep the + and −
   joints about 20 mm apart, so that they never lie side by side.
3. **Wire on a pad**: strip 2–3 mm, tin the wire and the pad, lay the wire flat along the board, reheat for 2–3 s
   until the fillet forms. The wire must not bend at the pad: hold it with a dab of neutral-cure silicone 10 mm away.
4. **Window joint** (TVS on the two leads): cut a 4–5 mm window in the insulation with a blade (silicone strips easily),
   wrap the TVS lead twice around the bare strands, solder, cut the excess lead, shrink a sleeve over it.
5. **Ferrules** on every stranded wire under a screw: strip the length of the ferrule's metal, crimp square, no strand
   outside. Never put a tinned wire end under a screw: the solder creeps and the screw loosens.
6. **Inspect** each joint: a smooth fillet, shiny (leaded) or satin (lead-free), that still shows the strands; no
   spike, no ball, no stray strand. Clean the flux with isopropyl alcohol. Give each splice a firm tug (pads: visual
   check only). With the multimeter: continuity from end to end, none between + and −.

## 4. Bench test of the wireless pair

Before printing. The currents of the model are an estimate (`cad/coupling.py`): this test decides.

**Setup.** Use temporary connections (crocodile leads, the spare lever connector). If a board has pads, solder T0 or
R1–R2 now: they are final anyway.

- 24 V adapter → barrel-to-terminal adapter → 1N5822 in the + (band towards the transmitter) → transmitter input. A
  multimeter in series in the + reads the input current.
- Receiver coil on the table with its ferrite disc underneath, the spacer on the coil, the transmitter coil on the
  spacer with its ferrite on top: a ferrite on the outer side of each coil, the coils facing each other, as installed.
  The spacer is measured from one coil face to the other.
- 10 Ω 5 W resistor across the receiver output, a multimeter on the output.

**Measurements**, noted in the table:

1. Receiver away: transmitter input current (idle draw while the robot is out).
2. 13 mm, centred, **no load**: output **≤ 5.5 V**. Above it, stop: this receiver is not fit for the board.
3. Under the 10 Ω load: output **≥ 4.8 V** at 13 mm centred, at 13 mm **25 mm off centre**, at 8 mm and at 22 mm
   centred; input current each time.
4. 30 min at 13 mm centred under the load, with the cell in its holder 3 mm under the receiver ferrite: temperatures of
   the receiver board, the ferrite and the cell. The cell must barely warm: more than about 5 K above the room is a
   warning, since it charges in summer and a Li-ion cell may only be charged up to 45 °C.
5. Metal roof (step 0): repeat item 3 at 13 mm with a sheet of the roof material 90 mm above the transmitter.

| Measurement | Expected | Measured |
|---|---|---|
| Input current, no receiver | not published | |
| Output, no load, 13 mm | ≤ 5.5 V | |
| Output, 0.5 A, 13 mm centred | ≥ 4.8 V | |
| Output, 0.5 A, 13 mm, 25 mm off centre | ≥ 4.8 V | |
| Output, 0.5 A, 8 mm / 22 mm centred | ≥ 4.8 V | |
| Input current, 0.5 A, 13 mm centred | efficiency = 2.5 W / (24 V × current) | |
| After 30 min: receiver board / ferrite / cell | cell ≤ room + 5 K | |

**Pass:** at least 4.8 V under 0.5 A at 13 mm and 25 mm off centre, at most 5.5 V with no load. Otherwise set the
measured figures in `COIL_TABLE` or a smaller `COIL_GAP_NOM`, regenerate and see whether the checks still pass.

## 5. Print, dry fit, seal and clip tests

1. Print the parts with the settings of the [README](README.md#parts-to-print-stl-already-oriented-for-printing).
2. **Dry fit**, nothing bonded: the TPU ring slides down over the spigot and its heel rests on the ledge; the lid goes
   on and both arms click; the board clips into the cradle; the holder sits on its plinth; the receiver coil fits its
   recess under the lid.
3. **Vent.** Degrease the outside of the rear wall (−x) and stick the ePTFE vent over its Ø4 hole, below the skirt.
4. **Seal ring.** Smear silicone grease on both lips and push the ring down over the spigot until its heel sits on the
   ledge, V opening upwards (the outer lip leans out). Free ring: about 3.4 mm from one lip tip to the other, for a
   2.5 mm gap between the spigot and the skirt. Pushing the lid on takes about 1 kg by hand.
5. **Shower test**, empty enclosure: paper towel inside, lid closed, 5 minutes under the shower: the towel stays dry.
6. **Clip test**: open (press both noses in through the windows with a pen tip, about 9 N each, and lift) and close 10
   times: no whitening at the arm roots.

**Pass:** dry towel, arms intact. Otherwise reprint the ring (torn lip, lip without contact) or check the shrinkage of
the lid and the base.

## 6. Garage end

In the IP65 box at the socket:

1. Fit the barrel-to-terminal adapter in the box. The barrel plug of the 24 V adapter enters through a gland wide
   enough for its moulding (M20) and plugs into it (**G1**).
2. Clamp the anode of the 1N5822 (the end without the band) in the + screw terminal (**G2**), band towards the cable.
3. Pass the 3 m cable through the box gland, with a drip loop below the box. Strip 40 mm of sheath, 11 mm of the brown
   core for the lever connector, and the ferrule length of the blue core.
4. Cathode of the diode and brown core in a 2-way lever connector (**G3**); blue core with a 0.75 mm² ferrule in the −
   screw terminal (**G4**). Tape the lever connector and the diode down so that nothing moves.

**Pass:** adapter plugged in, cores apart at the far end: **brown at +23 to +24 V relative to blue** (the diode takes
0.3–0.5 V). 0 V: the diode is reversed or the adapter is not centre positive. Unplug the adapter.

## 7. Coil housing and 24 V cable

1. Slide an M6 nut into each lug pocket, screw the 79 mm rods in down to the bottom of the blind holes.
2. Bond the transmitter coil on the floor with thin double-sided tape (the cavity centres it), leads towards +x. Stick
   the ferrite disc, cut to Ø88, over it, and the transmitter board on 1 mm foam tape on the ferrite, on the +x side.
3. **Thread before any joint**: the dome nut and the seal insert of the PG7 gland, then the gland body fitted in the cap,
   all on the cable; then the heat-shrink sleeves of T1 and T2.
4. Strip the sheath so that about 10 mm of it stays inside the housing, under the gland seal: the gland grips the
   sheath, never the cores. Leave about 80 mm of core to reach the board.
5. **Live check before joining**: adapter plugged in at the garage end, cores apart: brown at +23 to +24 V relative to
   blue. Unplug the adapter.
6. Joints **T0** if the board has pads, then **T1** brown on +, **T2** blue on − (splices 20 mm apart, adhesive
   heat-shrink), or ferrules if the board has terminals.
7. Tighten the gland on the sheath, leave a small loop inside, tape the splices flat on the ferrite.
8. Slide the cap onto the rods and clamp it with a washer and a nut per rod.

**Pass:** adapter plugged in, the receiver coil held about 10 mm under the housing floor: its output reads about 5 V
with no load. Unplug the adapter.

## 8. Receiver on the lid

Before turning the lid over, mark the +x side (the arrow) and the +y end on the inside of its skirt: once it is upside
down, left and right swap.

1. Degrease the recess under the lid with isopropyl alcohol. Bond the receiver coil in it with thin double-sided tape,
   leads towards +y. The recess is 9 mm off centre towards +y.
2. Cut the ferrite sheet to a Ø88 disc and stick it over the coil.
3. Stick the receiver board on 1 mm foam tape onto the ferrite: long side along y, centred on the coil along y and
   shifted 4.6 mm towards +x, output towards +y. Lid on the base, it must fall between the board cradle (−x) and the
   battery holder (+x).
4. **Lead pair**: red and black 0.5 mm², 150 mm (or the vendor leads). Solder the TVS across them, 10–15 mm from the
   ends that go to the adapter, **band on the red** (**U3, U4**, window joints). Sleeve each joint, and the TVS body
   with Kapton or a sleeve. Crimp the ferrules on both ends. If the terminal pins are reachable under the adapter board,
   soldering the TVS straight on its VBUS and GND pins is as good; each screw terminal keeps a single ferrule either way.
5. **Diode test of the pair**, before it touches the receiver: red probe on the black ferrule, black probe on the red
   ferrule: 0.5–0.8 V (the TVS conducts forward, it is the right way round). Probes swapped: OL. The opposite result
   means the TVS is reversed: it would short the 5 V at the first docking and could destroy the receiver.
6. Join the pair to the receiver (**R1** red on +, **R2** black on −), as set in [step 3](#which-joints-to-solder).
7. Red ferrule in VBUS (**U1**), black ferrule in GND (**U2**) of the USB-C adapter: one conductor per terminal, screws
   tight, tug.

**Pass:** lid right side up on two 20 mm blocks, coil housing on an 8.5 mm non-metallic spacer on the lid, its coil
centred over the circle engraved on the lid, adapter plugged in at the garage end: between the VBUS and GND terminals
of the USB-C adapter **4.9–5.3 V**, never above 5.5 V. Unplug the adapter.

## 9. Board, battery and antenna in the base

1. Degrease the inside of the −y wall and bond the FPC antenna on it, centred, its lower edge about 3 mm above the
   floor.
2. Clip the board into the cradle, components up, module towards the antenna wall: slide one long edge under a snap
   arm, press the other edge down until it clicks. Snap the u.FL plug straight down onto the module (**A1**) and coil
   the spare cable loosely on the floor (bend radius at least 5 mm).
3. Tape the holder onto its plinth along the +x wall, pushed towards +y. Its leads run around the place of the receiver
   board, above the cradle pillars, to the battery socket.
4. **Battery polarity**, before the cell touches the board:
   1. Board socket: power the board from a computer on the USB-UART socket, no cell. The charger puts about 4.2 V on the
      battery socket: the pin that reads positive is the +. A slip of the probes does no harm, the charger limits the
      current.
   2. Holder: cell in, measure at the back of the plug, on the metal contacts: which one is the +.
   3. If the + of the plug would land on the − of the socket, swap the two contacts in the plug housing: lift each latch
      with a needle, pull the wire out, swap, push it back until it clicks, measure again. Bare leads: cell out, splice
      the pigtail (**B1, B2**) with its + on the red, then measure.
   4. Plug in (**B3**) only when + meets +: a reversed cell destroys the board.
5. **First flash**, lid open, cable on the USB-UART socket: `pio run -e s3lipo -t upload`, then the Wi-Fi setup
   ([firmware/esp32-gateway, Setup](../../firmware/esp32-gateway/README.md#setup)). Later updates go over Wi-Fi
   (`pio run -e ota-s3lipo -t upload`).
6. **Power readings** in `http://dumbyluba-esp32.local/status`:
   - cable in: `power.vin_present` `true`, `battery_mv` about 4,200 (the charger output), level −1, yellow charge LED on
     (off once the cell is full);
   - cable out: the board keeps running (uptime goes on), `vin_present` `false`, `battery_mv` close to the cell voltage
     measured with the multimeter, `level_percent` at 0 or more.

**Pass:** both readings as above. Otherwise check the plug, the cell and the board revision (the dividers are those of
Rev B).

## 10. Full test on the bench, then closing

Everything as it will be installed, except the bonding:

1. Plug the USB-C adapter into the native socket (**U5**), or the socket on the battery side (step 1). Coil the lead
   slack loosely above the adapter, under the ferrite, away from the snap arms and the skirt.
2. Lid right side up on two 20 mm blocks beside the open base (the 150 mm leads allow it), coil housing on the 8.5 mm
   non-metallic spacer on the lid, its coil over the engraved circle. Plug in the adapter at the garage end.
3. Within a few seconds: `vin_present` `true`, yellow charge LED on (off once the cell is full).
4. Multimeter: VBUS–GND at the adapter terminals **4.9–5.3 V**; the board's +5V rail (pin 21 of the EXT1 row,
   +5V on the Olimex pinout) **at least 4.3 V** while the Wi-Fi transmits (a page of the gateway reloading).
5. 30 min like this: the receiver board and the cell only warm slightly (step 4 figures).
6. Wi-Fi signal of the gateway (`rssi_dbm` in `/status`) with the transmitter on and off: no clear difference.
7. Unplug at the garage end: `vin_present` `false` and the board runs on.
8. **Closing**: silica gel sachet in, lips re-greased if wiped, lid arrow towards +x, push the lid down evenly until
   both arms click into their windows. Housing back on the spacer, adapter plugged in: `vin_present` `true` with the lid
   closed.

To open later: press both noses in through the windows with a pen tip and lift; unplug the USB-C adapter to set the
lid aside, or leave it plugged and lay the lid beside the base.

**Pass:** every reading above.

## 11. Installation

1. **Enclosure.** Degrease the deck and the enclosure bottom with isopropyl alcohol. Bond the enclosure with VHB (on the
   shim if the deck is crowned), lid arrow pointing forward, about 15 mm behind the camera and on the side opposite the
   rain sensor, at least 30 mm from it. Press for 30 s, then leave it 24 h before driving.
2. **Bridge and housing: the position sets itself.** Fit the bridge onto the rods: a nut and a washer under each boss,
   a washer and two nuts above the crossbar, loose. 24 V unplugged, robot docked, an 8.5 mm gauge on the lid (drill bit
   or any 8–9 mm block), the housing on it, its coil centred over the circle engraved on the lid. Put the VHB on the
   bridge plate, push the bridge up against the underside of the roof and press.
3. **Height.** Robot docked and gauge in place: tighten the nut under each boss against the bridge, then lock the two
   top nuts against each other. Remove the gauge: **never power the transmitter with a metal gauge between the coils**,
   it heats up by induction. One turn of a nut = 1 mm (+19 / −15 mm of travel); ±1 mm is enough.
4. **Cable.** Fix it under the roof with adhesive tie mounts and UV-resistant ties, drip loop before each gland. Close
   the IP65 box and plug the adapter into the socket.

**Pass:** robot docked, `vin_present` `true`.

## 12. Commissioning checks

1. **Presence**: `vin_present` `true` within a few seconds at each of **5 dockings** (send the robot out and back to
   the base). A miss: check the height and the centring of the housing, then the docking scatter (step 0).
2. **Away from the base**: `vin_present` `false`, `battery_mv` reads the cell; the level goes down slowly (about
   22–29 h of runtime, estimate).
3. **Radio**: Wi-Fi RSSI of the gateway, the robot's Bluetooth link and the **RTK FIX** layer of a signal survey,
   before and after the installation, and with the transmitter on and off.
4. **Over the first week**: the level when the robot leaves in the morning. If it drifts down from one day to the
   next, see step 13.
5. **In summer**: the temperature inside the enclosure (the module is rated 65 °C ambient), and the vent clear.

**Pass:** 5 dockings out of 5, no loss of RTK FIX or Bluetooth link due to the transmitter.

## 13. Later: faster charge (R4)

Only if the level drifts down from one day to the next. R4 (0402, 10 kΩ, marked Rprog next to the BL4054B charger)
sets the charge current, I = 1000 / R: 3.3 kΩ (1 %) gives about 300 mA, inside the 2–10 kΩ range of the schematic.

1. Cell out, board out of the cradle. Flux, fine tip at 300–320 °C (or hot tweezers).
2. Remove the 10 kΩ, clean the pads with wick, tin one pad, place the 3.3 kΩ with tweezers, solder both ends.
3. Check under a magnifier: no bridge, both ends wetted.
4. Back on the bench (step 10): charge LED on, rail still at least 4.3 V. The charger then dissipates up to about
   0.3 W: watch the internal temperature in summer.

## Values measured → parameters

| Step | Value | Parameter in `cad/params.py` |
|---|---|---|
| 0 | docking scatter along / across | `DOCK_DX`, `DOCK_DY` |
| 0 | deck crown | `DECK_R`, `DECK_CROWN_Y` |
| 0 | deck, camera and roof heights | `DECK_Z`, `CAM_X0`, `CAM_TOP`, `ROOF_Z` |
| 1 | receiver and transmitter boards, receiver coil | `RX_BOARD`, `TX_BOARD`, `RX_COIL_OD` |
| 1 | USB-C adapter | `ADAPT` |
| 1 | battery holder | `HOLDER_L`, `HOLDER_W`, `HOLDER_H` |
| 1 | board: component heights, u.FL corner, sockets | `COMP_TOP`, `COMP_BOT`, `UFL_X`, `USB_DX`, `BAT_JST_Y` |
| 1 | cable thicker than 6.5 mm (PG9 gland) | `PG7_D` |
| 4 | output versus distance | `COIL_TABLE`, `COIL_GAP_NOM` |

Then regenerate ([README](README.md#regenerating-after-measuring)): the generator must end with `Checks: OK`.
