# Version history

The current version is the `versionName` in `app/build.gradle.kts`. The version is only bumped for a GitHub release; changes made since the last version are
listed in the `Unreleased:` entry at the end of this file until then. Details of recent versions are in the documents under [docs/](docs).

Version 0.3.0: touch zoom/rotation/panning, Lines and Checkerboard modes, outer border and no-go passes (orange). Computation compared across several orientations and directions, with safe links only. STOP in the Debug panel. See `docs/MAP_PREVIEW_TEST.md`.

Version 0.4.0: multi-zone selection (map and chips), computation progress per zone, rounded map with floating controls and a preparation panel. Each zone keeps its own orientation and sections; no invented inter-zone links.

Version 0.4.1: border passes are now taken out of the blue routes and drawn separately, as orange dashes (outline lap and no-go). The perimeter lap is still counted in the estimated meters, but the preview no longer mixes it up with the mowing rows.

Version 0.4.2: the preview is drawn as stripes to the scale of the robot's cutting width (0.40 m by default, adjustable). Since each pass is drawn separately and semi-transparent, overlaps get darker and gaps show up. Borders are drawn the same way in orange, with a thin line for the theoretical path.

Version 0.4.3: palette reworked to stay neutral against the green of the zones. Cutting grid in semi-transparent white, borders in semi-transparent beige, 1 px opaque center line (theoretical path), borders drawn solid instead of dashed. The 1 px center line is opaque white.

Version 0.4.5: the number of passes on the outer border and on no-go outlines is adjustable (1 to 4). The rings are concentric: each additional pass is offset inward by the spacing, so never closer to the limits than the safety margin. The border not touching the outline is explained by this margin: the robot's center stays "margin" away from the limit and the cutting stripe is 0.40 m wide, so an unmowed ring of half-width remains around the outline. Reducing the margin (0.3 m) shrinks it; this is a safety choice, not a drawing defect.

Version 0.4.6: the map takes the full screen height (no more scrolling below the map on the Map tab). Zones, mode, settings and the GENERATE button are grouped in a dialog opened by the floating button. The loading dialog is removed: the route is drawn live on the map as the orientation search progresses (partial previews published by the planner).

Version 0.5.0: UX/UI overhaul inspired by the Mammotion app. A single theme (`ui/theme`) sets the signature green palette, light backgrounds and rounded corners; shared components (`ui/components`) provide cards, stat tiles, status chips and label/value rows. Navigation moves to a bottom bar with four tabs (Home, Map, Robot, Account): the home screen shows the robot's state, a clickable map preview and telemetry as tiles; the diagnostics panel is split into sub-tabs (Robot, Tests, Blades, Logs, Settings); the Account screen takes over the Mammotion login cards. The emergency stop remains reachable without scrolling (dedicated button at the top of the home screen and of the Robot panel), on a red background like the stop in the original app. No diagnostics function is changed: this is a reorganization and a reskin.

Version 0.5.1: dialogs become full width (`LubaDialog` component, reduced margins, scrolling content and actions pinned at the bottom) and checkboxes adopt the brand green through `LubaCheckbox` / `LubaCheckRow` (the whole row is clickable, light green background when the option is on).

Version 0.5.2 to 0.5.5: styling pass — map colors centralized in the theme, spacing grid and `LubaSection` sections, `ResultRow` / `SliderRow` / `EmergencyButton` / `LegendSwatch` components, harmonized STOP, then readability of the UI code (`ConnectionState` and `ShapeKind` enums, single French formatting, `MapScreen` reviewed).

Version 0.6.0: dark theme following the system theme by default, with a System / Light / Dark choice in Debug panel → Settings (choice remembered). Palette, shapes, shared components and map adapt to both themes; label plurals fixed ("1 zone", "3 zones").

Version 0.7.0: supervised random walk in Debug panel → Navigation (real robot, random segments with STOP between each segment, live map with robot and track when available, optional mowing with OFF check and ON confirmation). Bounded `DrvMotionCtrl` command, continuous guards, maximum radius and zone confinement, measurements of displacement and stopping delay to calibrate the raw units.

Version 0.7.1: blade start fixed based on real logs — two-step sequence (manual mowing mode then discs) with the command held, zero speeds suppressed during the start phase (idleness that blocked the start on firmware 1.30), alternative `SysKnifeControl` command (upstream joystick) available for testing, decoding of `knife_status` / `cutter_mode`, and random-walk mowing that tolerates the disc starting while driving. See [BLADE_TESTS.md](docs/BLADE_TESTS.md).

Version 0.7.2: supervised automatic navigation with or without blades (single-tap start), separate height feedback with manual observations, and a Debug Obstacles tab (stationary bumper / learning). Handling of **local** point obstacles (swing leg, tree, post, hole, low branch, other): learning by slow approach with bumper contact, immediate STOP and position estimated from RTK + heading + LUBA geometry, save proposal, then manual editing of position / radius / margin and incident history. No Mammotion no-go zone is created: obstacles live in the app's private file, are drawn on the map and weigh on the planner through a reserve disc (physical radius + margin + 0.43 m turning envelope). See [navigation](docs/NAV_RANDOM_TEST.md), [height](docs/BLADE_TESTS.md) and [obstacles](docs/OBSTACLE_TESTS.md).

Version 0.8.1: harmonized UI flow. Compact STOP above the navigation when a link or a test is active, hidden when disconnected; home screen with the next step and access to the connection; fixed Robot tabs with separately scrolling content; map options grouped and a single floating button with the grass icon giving access to robot mowing or the optimized preview, zone selection directly in the native preparation. Mowing follows the steps zone choice / preparation / supervision / verification. Obstacles follow detection / proposal / management, with delete confirmation. Adaptive-height buttons, accessible checkboxes and keyboard-friendly dialogs. No change to robot commands and no additional physical validation.

Version 0.9.0: **DumbyLuba** identity, Gradle project name and Android label renamed. Vector adaptive icon (robot and grass), Android 13+ monochrome variant, animated Android 12+ system splash and a short, interruptible Compose intro on a forest background with a garden drawing and the name appearing. The `fr.luba.poc` identifier stays the same so that the existing install is updated with its data. Historical APK names are unchanged.

Version 0.12.0: **LubaBrain** map (local outline fixes, geolocated incidents and proposals). **Removed in 0.22.0**: computation uses the robot's map and the learned local obstacles directly; the feature will be redone later.

Versions 0.10 to 0.11: mowing simulation, orientable base and docking, passages and links, real BLE route, cloud session and position through the API. Versions 0.13 to 0.24: single trajectory engine, continuous mowing, start nearest the robot, geometric cache and fast computation on the Fold, Mammotion-style screens, premium home screen, robust tracking with remembered calibration. Details are in the documents under [docs/](docs).

Versions 0.25 to 0.27: gateway placed on the robot (Redmi A1 then ESP32 LILYGO T-Call) with autonomous route tracking and safety stop, terrain and slope surveys, Optimized mowing mode per zone part, interface overhaul, live map, live robot camera and obstacle photo after a contact, ultrasonic probe, return to base and firmware update through the Mammotion account. Before publication: real data removed from test fixtures, Mammotion product photo replaced by an original illustration, ESP32 access point password unique to each board.

Version 0.31.0: **adjustable start point** in the route preview. By default mowing starts nearest the robot; **Change** then a tap on the preview map recomputes the route from that point (in a chosen zone, moved to the nearest free point where the robot can pivot). **Save for <zone>** remembers this point as the zone's default start: it applies when the zone is mowed first, otherwise the start stays nearest the robot. **Nearest** and **Forget saved start** go back to the default behavior. See [preparing a mowing session](docs/features/mowing-preparation.md#start-chosen-or-saved-per-zone).

Version 0.32.0: **signal surveys in Service**. The survey is automatic: every robot move (mowing, move to point, return to base, manual control) feeds the continuous signal map. Service → **Signal surveys** shows its status (version, measurements, measured layers), a colored preview, the history and **Show on map**; the dedicated run (large loop or grid, blades stopped) remains available from this page and is no longer a **Mow** mode. On the map, the **Layers** button returns to the side bar: the layer bar stays visible even without a survey ("No survey on this map", access to the history), the continuous map is also overlaid on the Mammotion account map or on a map re-read in the same frame, and a survey from the history can be overlaid on the map (**Show on map**, cross to go back to the continuous map).

Version 0.33.0: **photo of the actual robot model** on the home screen and at the top of the Service tab, instead of the generic illustration. The model (LUBA AWD, LUBA 2 AWD, LUBA 3 AWD, LUBA mini AWD, LUBA mini 2 AWD) is deduced from the Bluetooth name prefix or the Mammotion account product key, and its name is shown under the MAMMOTION overline. Unknown model or recent Luba without a photo: generic illustration. See [interface](docs/features/interface.md#device-home).

Version 0.33.1: **terrain no longer inverted**. The automatic orientation of the gateway phone is deduced from the thrust of the robot's starts and stops; since the tilt arrives about 1 s later than the position, the thrust fell on the 2nd measurement of the pass and the orientation found was flipped by 180°: blue (low) on high ground, brown (high) in hollows. Each start now compares the first 3 measurements of the pass with the next 3 (and each stop the last 3 with the previous 3); an inconsistent result is no longer kept, and those measurements are excluded from the terrain. An orientation **Saved** by the flat-ground reference while the terrain was inverted remains wrong: choose the phone's actual position, then redo the reference. See [terrain](docs/RELIEF.md#phone-orientation-automatic).

Version 0.34.0: **mowing history and end-of-mowing report**. Every real mowing session (blades running) is measured from launch to finish: duration off and on charge, battery consumed and recharged, recharges, cut distance, obstacles bypassed and resumes, against the estimate frozen at the start (computed with the robot's actual battery). At the end, a **report** opens (with a "Mowing finished" notification): estimated and actual duration and recharges with a verdict (on target within ±10%, X% longer or shorter), observed battery life, recharge speed and duration factor. Service → **Mowing history** lists the last 200 mowing sessions and reopens each report. **Later estimates adapt**: duration factor (pivots, links, returns), battery life and recharge duration observed over the robot's 8 most recent sessions replace the settings once there are enough measurements; a trial mowing session can be excluded. See [mowing history](docs/features/mowing-history.md).

Version 0.34.1: **a single camera thumbnail on the map**. The live view was shown both at the top right and at the bottom left, where it flickered: the fallback thumbnail (player shown to decode obstacle photos) fought over the player with the map's thumbnail while the stream was opening, and reappeared when the view was hidden. It is no longer shown when the map or manual control shows the view (as soon as it loads), nor for the stream of the hidden view. No more crossed-out camera icon: the map thumbnail no longer has a close button and the camera button keeps the same icon, green when the view is shown. Status messages are replaced by a loading animation (green arc around a camera) until the first frame; an impossible stream keeps a short reason. See [camera](docs/CAMERA.md#live-view-on-the-map).

Version 0.34.2: **camera no longer stuck loading**. The app could open as two stacked instances: the notification of the gateway, the relay or the robot link (and the deployment check) launched a second window instead of reopening the first. Each requested the video stream and they fought over the single player: the hidden one kept it (frame decoded into a 0×0 px area) and the second token reset the first frame, hence endless loading on the map. The app now has a single window, reopened by the notifications. See [camera](docs/CAMERA.md#live-view-on-the-map).

Version 0.34.3: **the simulation leaves the base like the robot**. Every departure from the station (first departure and resume after recharge) starts with the *Leaving base · slow forward* phase: straight line from the base to the link point at 0.1 m/s, without pivoting, like the real exit, then a link at normal speed. This duration is included in the reserve checked before each resume and in the estimates. The simulation also sets off as soon as the return threshold + 10 points is reached, like real mowing, instead of waiting for the resume threshold. The automatic pause in the background is shown in the log, and the base exit, the end and any blockage (with its cause) are written to the diagnostics. See [simulation](docs/features/simulation.md) and [MOWING_SIMULATION](docs/MOWING_SIMULATION.md#leaving-the-base--0343).

Version 0.35.0: **tight obstacle bypass, on the most favorable side**. After a contact (or an obstacle added during the mission), the remaining route is no longer linked through the navigation's comfort ring (≈ 1.2 m from the obstacle's center, first path found): each link first tries a tight detour — tangent, arc and tangent around the obstacle (≈ 1 m from its center) — on the left and on the right, checked by the same controls as the mission (safe area, envelope, pivots, tracking reserve). The side chosen is the cheapest: length and pivots, heavily penalized within 1.5 m of a zone edge, an exclusion or a saved obstacle, hence **the inner side near an edge**. With the blades stopped, the 50 cm rule at edges still takes priority. Bypasses are 5 to 16% shorter on the reference zones. The tracking message and the log (`route_obstacle_bypass` → `detours`) state the side. See [bypass](docs/OBSTACLE_BYPASS.md#tight-detour-and-side-choice-since-0350).

Version 0.36.0: **obstacles encountered on the map and difficulties heatmap**. Every bumper contact during an autonomous move is recorded with the object's estimated position, the bypass side and the photo taken after the back-off; stuck events, **wheel slip** (new detection, relative to the robot's usual progress, without stopping), lifts, lack of progress and route deviations too (`filesDir/difficulties.json`). On the map, two layers: **Obstacles** (contacts, card with photo on tap, **Dismiss** or **Save obstacle**) and **Difficulties** (heatmap). Taken into account in later routes: an object hit twice at the same spot becomes a **presumed obstacle** avoided by the preparation, blades-stopped moves go around difficult areas when the detour stays reasonable (×1.5 + 4 m), and bypasses pick the least difficult side. Settings and list in Service → Obstacles. See [obstacles encountered and difficulties](docs/DIFFICULTIES.md).

Version 0.37.0: **obstacle simulation driven by the real navigation, shorter transit after a contact**. In Service → Obstacle simulation, the simulated robot no longer moves edge by edge with a pivot at each vertex (uncorrected line deviation, erratic headings on finely cut borders): it is driven by the real mowing's tracking module (`PathFollower`, predicted pose, blade ranges, confirmed arrival, 30 cm safety stop) at the set forward speed, on a mechanical model of the LUBA 2 (`SimulatedRobot`, shared with the execution bench). Real mowing and simulation: an obstacle met during a **move without mowing** (link, access, return to base) no longer leads back onto the line just behind it; the whole move is recomputed by the shortest path to its destination (10.0 m instead of 13.7 m on an L-shaped transit; repaired routes never longer on the reference zones). See [bypass](docs/OBSTACLE_BYPASS.md#non-mowing-transit-direct-link-to-the-destination-since-0370).

Version 0.37.1: **robot icon faithful to the simulation**. The displayed pose always glided over 950 ms toward each new position (the real robot's rate, 1 Hz); the simulation publishes one every 50 ms, and each glide started again from the displayed pose: the icon stayed ≈ 1 s behind the simulated robot (10 to 40 s of route in fast playback), cut corners and its heading lagged, while the simulated robot followed the line correctly. The glide now lasts the observed interval between two positions (at most 950 ms): unchanged for the real robot, the icon goes through every simulation pose (route deviation in a right angle: 1.87 m → 0). Applies to obstacle simulation, mowing simulation and camera following on the robot.

Version 0.38.0: **fixes from the Oct 14 tests**. No more camera crash when the activity is recreated during an obstacle photo or a live view: each screen has its own container for the single player (`CameraPlayerView`), and the fallback thumbnail is no longer composed twice. The bypass interrupted that morning came from this crash. Any non-nominal robot protection (self-check 25 on Oct 14, and no longer only 11) can be unlocked without motion from the map, and the self-check details are requested from the robot and recorded in the log; the joystick states the exact reason for its stop. The gateway docks by itself through the official Mammotion return when the Fold is unreachable at the end of a return to base (same conditions as the Fold), and the Fold, when it comes back, only monitors. The pilot phone's Wi-Fi state is recorded in the log and cited in link drops; a status point is logged every 30 s during retries; gateway losses are no longer presented as "BLE loss" or "gateway silent". The Fold and the Redmi keep their Wi-Fi active during tracking. The gateway's tracking events reach the Fold with their fields (pose, heading, deviation).

Version 0.38.1: **border following in its own menu, an obstacle in front of the base no longer blocks routes**. Border following leaves debug mowing (no more Painted zone / Border selector). It has its own entry, Service → Robot motion tests → **Border following**, just below the navigation test. During the Oct 14 tests, an obstacle saved 82 cm from the station's approach point made every computation fail with "Base entry axis outside the accessible passage": its 30 cm margin forbade the pivot in front of the base. `DockClearance` now reduces the margin of a learned obstacle near the docking corridor just enough for that pivot (here 30 → 17 cm), without ever reducing its physical radius. The rule applies to computation (mowing, border, painted zone, recharge) and to the real tracking guards (Fold and gateway); the `obstacle_dock_margin` event is logged at launch. An object physically too close to the corridor is refused with a message naming it. See [obstacles near the base](docs/features/obstacles.md#obstacles-near-the-base).

Version 0.38.2: **mowing route preview possible again with an obstacle in front of the base**. 0.38.1 adjusted the margin of a learned obstacle near the docking corridor for navigation and border following, but the pass planner still received the full margin. Result: the map preview failed for every zone ("No accessible safe entry" with the robot charging, "No accessible complete order" otherwise). The adjusted margin is now passed to the map preview, the painted zone and the obstacle simulation (`DockClearance.planning`). Test `DockObstaclePreviewTest`: real station and obstacles from Oct 14, Aire de jeux and every zone, robot charging or in the garden.

Version 0.38.3: **robot animation stable while zooming**. On the obstacle simulation map, the first finger of a pinch was taken for a tap: the object jumped under the finger, the simulation was reset and the robot disappeared from the route. A stroke (or placing the object) now only starts once the gesture is recognized as single-finger (dragged beyond the touch slop, or tap released); painted zone and border following benefit as well. On the Map screen, the robot's position (part of the framing) restarted the gesture detector on every reading and cut off the ongoing pinch during a route. Finally, in fast playback, the wheel lugs — visible once zoomed in — turned randomly or backwards (stroboscopic effect): each side now advances by at most 40% of a step per frame (`WheelOdometerTest`).

Version 0.39.0: **route exits recovered, bypasses with tracking tolerance**. On Oct 14 at 14:17, at the end of a bypass, the robot pivoted right at the edge to resume the border pass. The gateway stopped ("Robot envelope outside the safe corridor", 14 cm deviation) and mowing with it. Now a route exit (route deviation, envelope outside the corridor, return drift outside the safe zone) no longer ends mowing: STOP, blades stopped, **straight back-off along the track** until the chassis is back inside the zone, then a **blades-stopped link** to the route and resume (`DriftRecovery`, `route_drift_recovery` event). This applies to the Fold as well as the gateway. A new exit at the same spot rejoins the route 1 m further on; the stop is kept on the 4th consecutive exit at the same spot or after 30 resumes. Bypasses now keep **15 cm of tracking tolerance** (`TrajectoryPlanner.FOLLOW_TOLERANCE_M`) between the chassis and edges, exclusions and obstacles, including the pivot back onto the pass: detours 1.18 m from the object instead of 1.01 m, and the pass resumed further on when the return point is too tight. The obstacle simulation restarts with a heading to reconfirm after each back-off (like a new real tracking session) and can apply the same footprint check as the gateway. Tests: `DriftRecoveryTest`, `ZoneExit20261014Test` (real map and route from the log).

Version 0.39.1: **obstacles hit again are bypassed, mowing settings remembered, perimeter inset up to 1 m**. During the mowing sessions on the afternoon of Oct 14, the bypass was computed but did not succeed. The robot sometimes republished the same contact with another timestamp (entry counter unchanged): taken for a second contact, it stopped the mission at the start of the back-off. `RobotErrorMonitor` now relies on that counter (Fold and gateway). Through the gateway, the back-off stopped with "BLE interrupted": its keep-alive commands piled up; they are now periodic, as during the photo and the stop wait. A contact less than 4 h old becomes a presumed obstacle ("Obstacle hit recently"): resuming an interrupted mowing session and the next mowing session no longer head straight for the object. The guard of an obstacle the route already bypasses tolerates 15 cm on its margin, never on its physical radius (`FollowObstacleGuard`, Fold and gateway): heading noise during a pivot stopped mowing ("Local obstacle within the robot envelope"). Mowing task settings (height, speed, mode, spacing, laps, border order, recharge thresholds) are kept from one task to the next and across restarts (`MowingTaskStore`), like the travel speed. The outer lap inset (5 cm to 1 m) is shown with the height and speed; border following also accepts up to 1 m and starts from the mowing inset.

Version 0.39.2: **perimeter inset of 50 cm to 1 m accepted again**. Since the outer lap inset became adjustable up to 1 m next to the height and speed, mowing the Piscine was refused ("Residual area … m²; threshold or reference not reached"): the strip deliberately left along the outline counted as unmowed, and coverage dropped to 89% (50 cm) or 74% (1 m), below the 95% threshold. The area to cover (`PlanningTerrain.target`) now follows the outer lap's path: outline shrunk by the inset, corners and bottlenecks rounded by one robot length, widened by the historical 8 cm inset. The interior is still subject to the 95% threshold; with the 8 cm inset, nothing changes. Test `OuterOffsetCoverageTest`: Piscine with the saved obstacle and the objects hit on Oct 14 (50 cm and 1 m, 1 and 2 laps), and the 7 reference zones at 50 cm and 1 m (narrow Figuier and Potager included).

Version 0.40.0: **recorded outlines = outer side of the robot**. Zone limits and no-go zones recorded by the robot describe the outer edge of the chassis, not its center. All center paths therefore stay **at least half a width (25.7 cm)** from the outline (`RecordedBoundary`):
- outer lap at 25.7 cm plus the set margin;
- no-go laps at 25.7 + 5 cm, compared with 8 cm before, when the robot entered them by 18 cm;
- passes and links never closer.

During a pivot or a tracking deviation, the chassis may overhang the outline by at most 15 cm; this is the area used by the Fold's and the gateway's footprint checks. The "Outer lap inset" setting (25 cm, measured from the center) becomes **"Outer lap margin"**, measured from the robot's side: 5 cm by default, new key, hence a center at 30.7 cm. The survey lap margin becomes 10 cm, and border following also measures the deviation from the robot's side. Coverage is counted on what the blades can reach: a 5.6 cm strip along the outlines, set margins and corners rounded to the pivot radius excluded. The reference zones stay above 95%. Laps impractical for the chassis (no-go too close to the limit, passage narrower than the robot) are skipped instead of refusing the whole computation. A robot stopped too close to an edge to pivot first backs out straight along its axis. A route segment kept to the end finishes exactly on the base's approach point.

Version 0.40.1: **outer lap margin applied to no-go zones and passes** (bumper contacts at the border, Oct 14). A no-go zone's lap stayed half a width + 5 cm from its outline whatever the set margin (8 cm from the center before 0.40.0): it now follows the **outer lap margin**, like the perimeter lap, including where the perimeter runs along a no-go zone. Passes stay behind this lap (10 cm from the loop): the bumper stays at least at the no-go zone's set margin at the end of a pass. Without a lap (none requested or lap abandoned), passes ignored the margin and stopped at the pivot radius: they now stop at the lap distance + 20 cm, as behind a lap. Two no-go zones closer than twice this distance are bypassed by a single lap (an isolated lap passed less than half a width from its neighbor). The area to cover follows these strips. Pass cutting falls back to JTS's robust overlay when the classic one fails on the rotated area (Enfer at 1 m). With the app's default margin (5 cm), plans are identical to those of 0.40.0. Tests: `NoGoOffsetTest` (including two neighboring no-go zones), `CoveragePlannerTest`; `RoutePlanningTest` (Fosse) moves to the app's default margin, and the Fosse chimney (`OptimizedModeTest`) is detected down to y = −1.5 m.

Version 0.40.2: **resuming a mowing session interrupted after a contact possible again** (Oct 14, 17:31). Mowing had stopped during the back-off following a bumper contact ("Back-off deviation >12 cm", 55% mowed). Since 0.39.1, that contact immediately becomes a presumed obstacle (less than 4 h old), placed on the interrupted stripe; the resume re-prepared the saved preview with the presumed obstacles and difficult areas *of the moment*: the stripe crossed the new obstacle's reserve and preparation failed ("Resume impossible: Route outside the safe area"), or produced another plan refused by the footprint check. No trace of it remained in the diagnostics. The save now keeps the **presumed obstacles and avoided areas from the start** (`MissionAvoidance`), reused at each resume; for an older save (including the one from Oct 14), they are recomputed as of the start date, without the difficulties that occurred since. Saved obstacles remain those of the moment (a change still refuses the resume). A presumed obstacle that appeared since is bypassed during tracking ("Obstacle added on the route"), as intended since 0.39.1. A resume preparation failure is now logged (`simulation_preparation`, `RESUME_FAILED`). Tests: `MissionResumeAvoidanceTest`.

Version 0.41.0: **detailed mowing bar, pivots on slopes tolerated, passes stopped in the middle of the lap** (mowing on Oct 15, Jardin d'Eden).
- **Mowing bar**: "Mowed x%" measures the meters of cutting stripes over the whole mission, excluding moves, and no longer drops back to 0 after a bypass or a resume (it used to count route edges). The bar also shows the blade rotation reported by the robot (rpm or "stopped"), the reported height (with the setpoint during an adjustment), the battery, the actual / estimated duration and a progress bar. The "Mowing in progress" page shows the same information.
- **Pivot on a slope**: at the bottom of the Jardin d'Eden, each U-turn pivot made the robot slide 20 to 45 cm downhill, hence 12 "Route deviation >30 cm" stops in 10 minutes. During a pivot and the reconvergence that follows it (until back within 15 cm of the line, 2 m at most), the tolerated deviation becomes 60 cm, with the chassis inside the safe area and outside the base zone (`PivotSlide`, same rule on the Fold, the gateway and the simulation). Beyond that, the "Slide…" stop is recovered by a back-off then a resume.
- **Pass ends**: with an outer lap, passes stop half a cut inside its track, including in the corners and lobes the lap rounds off. Pockets recovered behind no-go zones did not follow this rounding: some passes went to within 1 cm of the lap, or even beyond (`ZigzagBehindLoopTest`).


Version 0.42.0: **no more mowing stops on the obstacle in front of the base or on a transient protection** (Oct 15 tests):
- **start inside an obstacle's reserve**: the straight clearance move is tracked (only an approach toward the obstacle or a pivot inside its reserve stops it; clearance stays active until the measured position has left the reserve), and a robot that entered the reserve of an obstacle the route already bypasses backs off and resumes instead of stopping mowing (on Oct 15, two stops at 09:06 followed by a joystick move);
- **transient protection** (self-check 41 on a single report, mowing ended at 84% and robot stopped for 31 min): tracking still stops, then the mission resumes automatically if the robot clears its protection and keeps it cleared for 3 s (30 s at most, 5 times per mission, never on lock 11).
Same rules on the Fold and the gateway.

Version 0.42.1: **contact with an object under the collision lock: back-off and bypass instead of a stuck robot** (Oct 15, 11:00).
- The LUBA 2 publishes self-check 25 in the contact report, before code -1014. Tracking took it for a transient protection: no back-off, passive waiting, robot left against the post. The robot is now stopped immediately, and the contact code is awaited for 2 s: the contact triggers the back-off, the photo and the bypass. Without a contact, the pause on protection is unchanged. Same rules on the Fold and the gateway (`CollisionLatch`).
- The back-off following a contact is allowed under lock 25. Resuming the route waits for the robot to clear the lock (30 s at most).
- **Unlock** under lock 25 makes the robot back off 30 cm in a straight line along its track, blades stopped, then waits for the lock to clear. The lock after STOP (11) keeps the motionless unlock.
- Measurements of the deviation from the path in this mowing session and avenues for improving tracking: same document.

Version 0.42.2: **right-hand map buttons never hidden**. On a short screen, the protection alert, the layer bar, the mowing resume or the other bottom panels covered the vertical bar (compass, station, recenter, follow, move to point, layers) and the camera button. Bottom panels keep the full width below the bar; those reaching up to it are narrowed to its left, and the bar is drawn on top (scrollable if the screen is too short for it).

Version 0.43.0: **camera that reconnects, obstacle exclusion size chosen on the map** (Oct 15).
- **Live camera**: it stayed loading when returning to the app, on the map or in manual control. The stream was only requested at the start of the move or press; if it stopped in the meantime (obstacle photo finished, Camera page left, failure), it was never requested again. A supervisor requests it again as long as the view is wanted, or picks up an already open stream. In the background, the stream is cut, then requested again on return. A frozen frame (6 s), a robot that left the channel or a lost Agora connection lead to a redisplay, then a new token (3 times at most). Tapping the failed view restarts it ([CAMERA.md](docs/CAMERA.md#live-view-on-the-map)).
- **Obstacles**: tapping a contact, a presumed obstacle or a saved obstacle on the map opens its card. There you set the type, the object's radius and the margin around it (0 to 2 m, shortcuts 0.3 / 0.5 / 1 m). The excluded area is shown. On Oct 15, a post that was hit could only be saved with the size of an estimated contact (0.2 + 0.3 m). A saved obstacle's card also lets you delete it ([obstacles](docs/features/obstacles.md)).

Version 0.43.1: **every bumper contact is recorded on the map**, as soon as the contact code is received and whatever happens next. Before, a contact was only recorded at the end of a successful bypass. The post hit on Oct 15 at 11:00 (mission stopped without a back-off) therefore appeared nowhere and could not be saved as an obstacle. The bypass then refines that same contact: position, side, photo, same card ([DIFFICULTIES.md](docs/DIFFICULTIES.md#what-is-recorded)).

Version 0.43.2: **tracking on the robot's center of rotation** (mowing on Oct 15).
- The LUBA 2 publishes a point located 8 cm behind its center of rotation (measured over 212 pivots, identical everywhere in the zone). Each U-turn moved it by about 16 cm, which produced a false overshoot at pass ends. Tracking (Fold, gateway, move to point, simulation) now checks the center: route deviation, pass ends, pivot slide, envelope and obstacles.
- Execution bench (4 zones × 3 speeds × 4 robots): mean actual deviation reduced in 41 of the 48 cases, maximum checked deviation brought down from 36 to 24 cm at 100%, mowing 2 to 8% shorter. In the very tight curves of the outer lap, the robot cuts the corner a little more at 30–50% (up to 23 cm): see [TRACKING_EXECUTION.md](docs/TRACKING_EXECUTION.md#published-point-behind-the-centre-of-rotation-0432).

Version 0.44.0: **pivot slide map, learned during mowing** ([real mowing](docs/features/real-mowing.md#slip-map-0440)).
- No sensor needed: any movement of the robot's center during an in-place pivot is a slide. Each measured pivot (Fold or gateway) feeds a map of one-meter cells, kept from one mowing session to the next. Recent measurements weigh more.
- Tracking uses it: the pass-end pivot starts earlier (or later) by the part of the expected slide along the pass axis (15 cm at most), and the predicted pose during a pivot includes it. The 60 cm pivot tolerance does not change.
- The gateway receives the cells around the route (300 at most; field ignored by an older gateway) and sends back its measurements.
- Execution bench with the Oct 15 slope (Jardin d'Eden, 50%): mean actual deviation from 4.1 to 3.5 cm, 9 fewer pivots and 14 s saved on the second mowing session.

Version 0.44.1: **wet grass from the weather for pivot slides** ([rain and weather](docs/features/rain-and-weather.md#wet-grass-and-slips-when-pivoting-0441)).
- Wet grass index from 0 to 1, computed every hour from the garden weather (Open-Meteo): rain over the last 72 hours weighted by age, dew then drying. On Oct 15: 1 at 09:00, 0.69 at 10:37, 0.23 at 12:30.
- The slide map keeps values normalized to dry grass and rescales them to the current grass (provisional coefficient: slide ×(1 + index)). Without a garden position or recent weather: no correction.
- Index written to the log at the start and end of each mowing session and with each measured slide, to recalibrate this coefficient. Garden weather card: "Grass" line.

Version 0.44.2: **lap around a no-go zone close to the limit, chassis inside the zone whatever the margin**. On Oct 15, the Fosse with 20 cm between the robot and the edges was refused at preparation ("Route outside the safe area") while it passed at 30 cm. A no-go zone there is 67 cm from the limit: at 20 cm, its lap (center 46 cm from the no-go zone) passed 21 cm from the limit, less than the chassis half-width (26 cm), hence the robot 5 cm outside the zone. The lap was only discarded if its center left the zone (the 30 cm case). Now a border lap (limit or no-go) must keep the whole chassis inside the zone, like the navigation that revalidates the mission: otherwise it is abandoned, the outer lap runs along that side and the zigzags keep their reserve. Test: `BorderMarginChassisTest` (every reference zone from 5 to 40 cm, full Fosse mission at 20 cm).

Version 0.45.0: **decreasing-height passes for tall grass** ([mowing preparation](docs/features/mowing-preparation.md#2-task-settings)).
Task settings → Mowing: **Height passes** (1 to 3) and **First pass height**. The task is mowed several times, lower and lower, down to the cutting height: 3 passes from 70 to 40 mm give 70 → 55 → 40 mm (at least 5 mm between two passes).
- A single prepared route contains all the passes (`CutPasses.expand`): simulation, real mowing, recharges, resume, estimate and "Mowed x%" progress use it as is. Every other pass is driven in reverse: it starts where the previous one ended, without a link, and cuts the grass in the other direction.
- Each edge carries its pass height (`SimEdge.heightMm`). On a pass change, tracking stops, commands the new height and waits for it, robot stopped, as at the start. Bypasses and recharges keep the current pass height; with the gateway, each pass is a separate tracking session at its own height.
- Resuming an interrupted mowing session restarts at its pass height; the Mowing in progress page and the resume panel show "Pass 2/3 · 55 mm". Older saves are read back as a single pass, with the same fingerprint.
- Settings kept with the other task settings.

Tests: `CutPassesTest` (heights, expansion, full simulation, save, 3 passes prepared on the 7 zones of the reference map with no added link), `PassHeightRangeTest`.

Version 0.45.1: **no-go margin held during pivots, recharge after a docking still in "returning"** (Fosse mowing on Oct 15, 25 cm margin). Four bumper contacts around the no-go zone (−38.5; −4.6), all during a pivot: the chassis corners sweep 43 cm around the center, not the bumper's 34.5 cm. At a pass end (center 60.6 cm from the outline), they passed at 17.6 cm; at the entry of the no-go lap (pivot placed on the lap, center at 50.6 cm), at 7.6 cm. The robot also slid 5 to 14 cm during these pivots.
- Pass ends facing a no-go zone at 43 cm + the margin from its outline (`CoveragePlanner`).
- No-go laps joined and left at an angle (`NoGoLoopLeads`): pivot well clear (pivot radius + margin), tangent curve over 1.2 m, no sharp angle on the lap; entry and exit checked together with the lap (`LocalMowingOrder`).
- Fosse at 25 cm: 92 pivots cut into a no-go zone's margin; none remain at pass ends or at a lap entry or exit. What remains are sharp angles inside the laps (hollows of a no-go zone, points of the outer lap around a no-go zone close to the limit, 8 cm at the closest) and a blades-stopped link in a narrow passage: rounding them lost coverage (Figuier, Aire de jeux, Enfer).
- Docking: the charging contact arrived in state 14 (returning) one second before state 11; the recharge required a station state and interrupted mowing ("Robot state incompatible with the station"), even though the robot was charging, and no more resume at 90%. Docking now waits for the return to end (30 s at most, `NativeDocking.settled`); the error message states the state.
Tests: `NoGoPivotMarginTest`, `NativeDockingTest`.

Version 0.45.2: **mowing track kept on resume, layer choice kept** ([resuming a mowing session](docs/features/mowing-resume.md), [map](docs/features/map.md)).
- The robot's actual track on the map covers the whole mowing session: it is no longer cleared when an interrupted mowing session is resumed (kept in memory, otherwise read back from disk after the app is closed) and its beginning is no longer lost beyond 12,000 points. The older part is simplified to within 2 cm (a straight stripe is reduced to its ends); the last 2,000 points stay raw for back-offs and clearance moves (`MissionTrail`).
- The track is saved next to the resume point (`mission-trail-<hash>.bin`, at most every 15 s, immediately at start, resume and interruption) and cleared with it (end of stripes, **Abandon**).
- The map layer choice (Wi-Fi layer, Terrain, Slope…, heatmap hidden, layer bar collapsed, terrain shading) is kept until the next change, between two openings of the map as between two launches (`MapLayerSettings`).

Tests: `MissionTrailTest` (4 km mowing kept in full, tolerance, raw tail, storage tied to the mowing session, corrupted file), `MapLayerChoiceTest`.

Version 0.46.0: **one direction after the other in checkerboard, one side of the zone before the other** ([preparing a mowing session](docs/features/mowing-preparation.md#how-the-route-is-computed), [sweep bar](docs/path-planning/ENGINE.md#sweep-bar-and-checkerboard-by-direction--0460)).
- Checkerboard: all passes in one direction are mowed before those in the other (10 to 30 direction changes per zone before, only one now). The second direction starts from the side where the robot is.
- Cell order: a virtual bar advances across the zone; the robot mows what remains on one side before moving on, instead of leaving a stripe and coming back to it by crossing the zone. The bar is tried across and along the passes, in both directions; the tidiest order is kept if it costs no more than 2% of route, otherwise the nearest-link order is kept.
- Reference map (0.25 m, zigzag): cells left behind 44 → 10 (Figuier), 19 → 13 (Aire de jeux), 12 → 5 (Piscine), 33 → 26 (Fosse), Enfer unchanged; durations from −1.6% to +0.5%, coverage unchanged. Checkerboard: −1% to +2.5% duration (Fosse), the price of a whole direction before the other.
Tests: `LocalMowingOrderTest`, `SweepBarOrderTest`; bench `SweepBarProbeTest` (`-PsweepBarProbe=true`).

Version 0.47.0: **return to base at the low threshold and resume at the high threshold no longer stop on an incident; threshold shown next to the battery**. Test on Oct 15 (16:15:07): low threshold of 20% reached, return handed to the gateway, but the start order was lost in a 2 s Wi-Fi drop; on reconnection, the gateway had no trace of any tracking and mowing stopped, with the robot at 20% far from the base. At the high threshold, the recharge stopped on the robot's first report more than 2 s late (up to 5.2 s through the gateway) or on the slightest Wi-Fi drop, and on Oct 15 at 13:59 on state 14 still published at the charging contact (fixed in 0.45.1).
- Tracking lost by the gateway: resumed from the robot's actual position, like a route exit and without skipping any cutting (4 times at most per mowing session); base exit resent 2 times at most.
- Return route and resume link: bypass after a contact, recovery from a route exit, pause on protection and lost tracking resumed, as during mowing. Before, any incident stopped the mission.
- Recharge: brief incident tolerated for 2 min (late report, Wi-Fi drop, contact or state misread), robot stationary; departure at the high threshold awaits a fresh, nominal state in the same way. Gateway link held during charging, link keep-alive suspended during a drop, confirmation lost in the drop abandoned without failure (other writes keep the strict delay).
- Display: next to the battery, low threshold when not charging ("↓ 20%" on the map, "return at 20%" on the home screen, red at that threshold) and high threshold when charging ("↑ 90%", marker on the charge bar). Thresholds of the current mowing session, otherwise those of the next task.
Tests: `RemoteLegsLostTest`, `ChargeWatchTest`, `KeepaliveLossTest`, `BatteryThresholdTest`.

Version 0.48.0: **end of mowing without needless recharge, shortened recharge for a small remainder, track cut instead of a straight line**.
- Low threshold: the robot estimates the energy needed for the remainder (cutting, links, final return, docking); if it would reach the base with at least 10% (energy increased by 25%), it finishes mowing without going back, with the emergency return lowered to 10%. Otherwise it goes back to recharge as before.
- Recharge: departure before the high threshold as soon as the battery covers the exit, link, remainder and final return above the low threshold; a small remainder no longer waits for 80 or 90%. Same rule when a mowing session is started with a low battery.
- Model: shortest battery life and longest duration factor between the starting estimate and the current mowing session (`MowingCalibration.finishModel`, `FinishPolicy`); the simulation and the simplified estimate apply the same rule (less estimated charging time: 8,520 → 7,635 s over 1,800 m in `MowingEstimateTest`).
- Displayed threshold: "↓ 10%" during a finish below the low threshold, departure level ("↑ 45%") during a shortened recharge.
- Track: a jump of more than 3 m (robot brought back by "Recharge", mowing resumed from the base with the Fosse track) cuts the track instead of joining it with a straight line across the zones; back-offs ignore this jump.
Tests: `FinishPolicyTest`, `MissionTrailTest`, `MowingEstimateTest`, `SimulationTest`, `MowingHistoryTest`.

Version 0.48.1: **correct robot rotation on the map**. The LUBA 2 publishes a point 8 cm behind its center of rotation (`DeadReckoning.PUBLISHED_POINT_BEHIND_M`, already compensated by tracking). The silhouette was drawn on that point: during a pivot, it turned around a point 8 cm in front of its center and the rear swept as if it were skidding, with the glide between two positions also cutting the chord of the circle. It is now centered on the center of rotation (`DisplayPose.published`), which stays still during a pivot, on the full-screen map and on the reduced maps (the obstacle simulation, already centered, is unchanged). The live track of a tracking session handed to the gateway also goes through this center (it drew a small loop at every pivot). Test: `RotationCenterTest`.

Version 0.49.0: **ESP32 gateway update over Wi-Fi, even during mowing**. Gateway firmware 0.2.0: `pio run -e ota -t upload` (single-use challenge, HMAC proof of the code, image verified by MD5), new version confirmed after 60 s with Wi-Fi, otherwise automatic rollback to the previous one. New setting Service → Local gateway → **Updates during mowing** (off by default), sent to the gateway (`ota` capability, CONFIG frame 0x61): when off, it refuses an update while the robot is being driven; when on, it announces its restart (`ota_begin`), stops the robot, updates itself and reconnects to the robot, and the pilot resumes mowing on its own from its saved progress (3 attempts within 6 min, otherwise an "Automatic resume failed" alert), with no failure alert during the restart. Tests: `GatewayOtaTest`, firmware native tests; tests on the board described in `firmware/esp32-gateway/README.md`.

Version 0.49.1: **contact without stopping mowing, readable stuck screen**. Test on Oct 15 (17:30 – 17:37, Fosse flower bed): two "Back-off impossible after the contact" stops (contact just after a pivot, no straight track behind the robot), then a collision lock (self-check 25) without a contact code, awaited for 30 s, then mowing stopped; on screen, two stacked technical panels covered the whole map.
- Collision lock without a contact code: handled as a contact (back-off, lock release, estimated obstacle, bypass) instead of a 30 s pause that could not succeed.
- Back-off after a contact without a straight track: 30 cm straight line, chassis checked on the map (edges, no-go zones, known obstacles), like the unlock.
- Screen: robot stuck and mowing interrupted in a single panel ("Robot stuck against an obstacle", progress, Abandon, Clear); stop cause in one sentence in **Mowing interrupted**, technical message behind **Details**; shortened supervision warning.
Tests: `ObstacleBypassTest`, `InterruptionSummaryTest`.

Version 0.50.0: **resuming an interrupted mowing session: Unblock and Resume further on**. The **Mowing interrupted** panel offers, in addition to Resume and Abandon:
- **Unblock**: straight back-off, blades stopped, heading unchanged, 1.5 m at most, up to the first position where the robot can pivot and travel with the mowing margins (otherwise the farthest one where it can pivot). The back-off follows the actual track, otherwise the route mowed just before the stop (known from the save, even after an app restart), otherwise a free line behind the robot; edges, no-go zones and obstacles are checked at every step, with the guards of the back-off after a contact. STOP button during the back-off. The robot then stays stopped.
- **Resume further on**: distance to skip in meters of stripe (slider, ± 1 m), or a point tapped on the map. The map shows the resume point ("Resume"), the stop point, the skipped stripes in orange and the remaining stripes live. The resume starts from this point without overlap; the skipped meters are saved and shown ("12 m skipped"). The resume route is prepared once and shared by the preview, the unblock and the resume.
Tests: `ResumeOptionsTest`, `MissionCheckpointTest`.

Version 0.50.1: **gateway "offline": real cause shown**. Test on Oct 15 (18:13 – 18:37): the Wi-Fi of the Redmi placed on the robot went from −74 to −87/−89 dBm; the link dropped every 3 to 6 s ("Wi-Fi gateway silent"), then reconnection failed with "Incorrect gateway code". The code was right: the Redmi did not answer in time, and it was the ESP32, advertised on the same Wi-Fi with another code, that refused. The message now gives the failure of the saved gateway ("192.168.0.189 unreachable (timed out); other gateway 192.168.0.187: …") and points out the gateway's weak Wi-Fi (below −70 dBm) in the drop and reconnection messages. Test: `GatewaySearchTest`.

Version 0.50.2: **smooth route preview when zooming**. Pinching the route preview stuttered badly: every zoom frame recomposed the map and rebuilt all its paths (thousands of passes, union of the zones minus the no-go zones, framing). The preview camera is now handed to the map and only read at draw time; paths, areas and framing are cached, and a zoom only changes stroke widths (likewise for the preview passes on the full-screen map). The white dot of the comet that runs along the route (and its tail) keeps its on-screen size while zooming, like the start point and zone numbers. Test: `LiveGeometryTest`.

Version 0.50.3: **readable Wi-Fi heatmap**. Wi-Fi coverage went from light green (good signal) to dark olive green (weak signal): the linear red→green gradient gave a muddy hue halfway, and the −100 → −50 dBm scale put a weak Wi-Fi (−75 dBm) in the middle, with red only appearing around −95 dBm. Signals and slope now use a vivid red → orange → yellow → green palette, almost opaque so that the lawn's green no longer browns the red, and the Wi-Fi scale goes from −80 dBm (red) to −50 dBm (green), orange around −70 dBm, the level at which the gateway link becomes unstable. The legend follows. Test: `SignalSurveyTest`.

Version 0.51.0: **working hours; self-check 23 explained**. On Oct 15, the "Robot protection active" panel appeared at exactly 21:00:00 (self-check 10 → 23, robot stationary and charging): this is the forbidden time window set in the Mammotion app, which "Unlock" cannot clear. The panel is replaced by a clear message (time window of the Mammotion app, to be changed in that app, more complete than DumbyLuba's); a mowing session that meets this state stops without a waiting pause. New **working hours** (Task settings, off by default): outside the window, no mowing starts, a mowing session in progress stops and returns to the base with the blades stopped (progress kept for the resume), and a robot left outside is brought back to the base along the "Recharge" route. Tests: `WorkWindowTest`, `SelfCheckTest`, `ProtectionPauseTest`.

Version 0.51.1: **smoothed heatmap** and **DumbyLuba's working hours put forward**. Signal surveys are no longer 1 m squares: each measurement spreads its color as a circle with soft edges, neighboring measurements merge into a continuous blob and their colors blend, like a real heatmap. Nothing is extrapolated beyond about 1 m from a measurement; the image is computed off the UI thread then stretched with smoothing. Messages about the Mammotion app's time window no longer present it as "more complete": DumbyLuba's cleanly stops mowing, brings the robot back to the base and resumes at the interruption point, whereas Mammotion's only makes the robot refuse work (self-check 23); disabling it is recommended. Test: `SignalHeatTest`.

Version 0.51.2: **back to 1 m squares for the heatmap**. The merged-circles rendering of 0.51.1 was not convincing in use: surveys are shown again as 1 m cells, with the red → orange → yellow → green palette of 0.50.3. The working-hours messages of 0.51.1 are kept.

Version 0.52.0: **DDS → ZMQ perception bridge in the ultrasonic probe**. The only new route to ultrasonic distances is the official app's `setZMQEnable` debug command. Service → Tests and diagnostics → Ultrasonic sensors, during a capture: **Robot DDS → ZMQ bridge** requests the robot's IP (`todev_networkinfo_req`), enables `todev_set_dds2zmq` (`perception_post_result` → `tcp://0.0.0.0:5555`) and listens on that port with ZMTP 3.0 (built-in client, socket type matched to the robot's); the bridge is disabled when the capture stops. Messages summarized on screen, the first 20 in hexadecimal in the log (`sensor_probe_zmq_msg`). From a computer on the same network: `tools/zmq-listen.py IP`. Test on Oct 15: the robot does open a ZMQ PUB socket on its port 5555, but publishes nothing while at the base (to be redone while moving). See [sensor probe](docs/SENSORS_PROBE.md#dds--zmq-perception-bridge). Tests: `ZmtpTest`.

Version 0.53.0: **task history with replay of the actual route**. On the map, the **Tasks** button becomes **History**: it lists the latest completed tasks (mowing sessions, signal surveys, blades-stopped runs), with the current task at the top; a tap opens its details. The details show the task's map with the prepared route and every actual position received during the task, colored by activity (mowing, blades stopped, return and recharge), then the report. **Play** replays the route (×10 to ×1000, recharges twenty times faster), and the slider places the robot at any moment (time, activity, battery). Every received position is recorded, timestamped, from 8 cm of movement or 6° of rotation (and every 10 s when stopped), with the map and the prepared route at launch; resumes extend the same track. The tracks of the 40 most recent tasks are kept. Surveys and blades-stopped runs enter the history without adjusting mowing estimates or opening the end report. **Mow** reopens the already computed preview (the role of the former Tasks button). Service → **Task history** opens the same details. Tests: `TaskTrackTest`, `MowingHistoryTest`; screenshots `UiShotsHistoriqueTest` (-PuiShots).

Version 0.54.0: **Service tab reorganized and pages harmonized**. The table of contents moves to five groups ordered from everyday use to diagnostics: *Connection* (Bluetooth connection, **Wi-Fi gateway**, **Home server** — the gateway and the relay used to share a single page), *Robot* (Manual control, **Cutting height**, Camera), *Garden and history* (Task history, Obstacles, Signal surveys, Rain and weather), *Supervised tests* (Command cutoff, Navigation test, Border following, **Obstacle tests**, **Blade test**, Trial mowing) and *Diagnostics* (Bluetooth diagnostics, Telemetry, Sensors and perception, Logs, Advanced settings). The robot card opens the connection; each entry shows a short status on the right ("in progress", "to test", height, obstacles). "Blades and height" is split: the height becomes a robot setting, the stationary discs and cutting while driving become the Blade test. "Obstacles" only keeps the data (list, difficulties, photos) and opens the Obstacle simulation (back to Obstacles); Contact, Learn and Bypass move to Obstacle tests. Avoidance settings and layers are separated from the difficulties log. Wireless debugging joins Advanced settings. All test pages follow the same order: safety warning at the top, tracking, settings with the supervision checkbox last, results, notes (Bluetooth diagnostics, Navigation test, blades, obstacles, border, trial mowing, simulation put back in this order). Manual control: same page from the home screen and from Service (stopping the Mammotion task included), camera button labeled instead of a stretched icon. Me: the "Service and diagnostics" entry, a duplicate of the tab, is removed. Fix: the task track write queue was read by a coroutine launched before its initialization (possible `NullPointerException` when `RobotBle` started). No command, guard or test activation condition has changed. Screenshots: `UiShotsServiceTest`, `UiShotsEssaisTest`, `UiScreenshotTest` (-PuiShots), all passing.

Version 0.55.0: **Notifications panel reworked**. The bell now opens the list of the latest notifications in chronological order, newest at the top, grouped by day ("Today", "Yesterday", then the date): level badge, type, time, robot, reason and repeats; a tap expands the state, battery, position and recommended action. A red dot marks what is new since the last opening, and the bell's badge only lights up for those (or if notifications are blocked). The ⚙ button opens the settings: Android permission, status of each level (Critical, Warning, Info) with direct access to the Android channel, reception test and clearing the list. The log stores structured entries; the old text history is converted on first launch. Tests: `AlertJournalTest`, `NotificationDaysTest`; screenshots `UiShotsAccueilTest` (-PuiShots).

Version 0.55.1: **false "Prolonged RTK loss" alerts fixed**. The critical alert fired with the robot stationary on its base, in full FIX. Two causes: FIX was read from `pos_level = 0`, whereas the robot sends `rtk.status = 4` (FIX) with `pos_level = 1` (1,972 reports recorded on Oct 15); and monitoring ran from connection instead of during a move. FIX is now read only from `rtk.status = 4` (`Telemetry.rtkFix`, consistent with PyMammotion's `RTKStatus`), and the alert only monitors during a route, a mowing session, manual control or a test (`RtkAlertPolicy`). As long as `pos_level` stayed at 1, the same faulty reading also prevented saving the last reliable position (the map's "Last FIX", position attached to alerts) and made the command cutoff test refuse to run ("RTK FIX position required"): fixed too. The positioning badge shows Fix instead of Single. Tests: `RtkAlertPolicyTest`, `LastKnownPositionTest`, `RobotAlertsTest`.

Version 0.56.0: **more readable map and reworked Map sheet**. The **Map** button opens a sheet that groups all the map settings, applied immediately and kept: map background (metric **Grid** tied to the map, **Dots** or **Plain**, as illustrated tiles), displayed elements (zone names, scale, animation of the planned route, obstacles encountered, difficulties), signal heatmap (display, layer, layer bar, history, flat-ground reference), map source, and an illustrated legend with the map's actual symbols. Rendering reworked: no-go zones with tight, outlined hatching, passages as a dotted path, route still to do in white and already mowed in dark green stripes (tracked mowing drew the plan in orange, which was confused with the borders), blades-stopped moves (returns, links, manual accesses, move to point) as blue dots, blue destination target. Saved obstacles (object, margin, envelope), presumed obstacles, contacts and difficulties keep the same thinness when zooming. Zone names and scale bar on the full-screen map. Tests: `MapDisplayTest`; screenshots `carte-reglages`, `carte-obstacles-trajet`.

Version 0.57.0: **validated borders in border following**. After a lap, **Validate this border at X cm** records the border (zone limit or no-go) with its chosen offset, the applied offset, the date and the measured deviation, and keeps them across launches. The service map draws each border in green (validated) or red (to validate), the selected border on an orange halo, with a legend; the list shows each border's status and offset, and the "Border followed" group counts the validated borders. Choosing a validated border reuses its offset; the validation can be withdrawn. A redrawn outline (centimeter fingerprint) goes back to "to revalidate". See [DEBUG_MOWING.md](docs/DEBUG_MOWING.md#border-following). Test: `BorderValidationTest`.

Version 0.58.0: **movable and resizable camera window**. The camera thumbnail on the map and the "Robot camera" thumbnail shown on other screens (Service, Robot…) are moved by dragging and resized by pulling the handle in their corner (bottom left on the map, top right elsewhere) or by pinching with two fingers, at a 16/9 ratio. A double tap on the handle puts them back at their original place and size. Position and size are saved for each thumbnail and stay within the screen (folding, rotation); a single tap keeps its effect (restarting a failed stream) and dragging on the thumbnail no longer moves the map. See [CAMERA.md](docs/CAMERA.md#live-view-on-the-map). Tests: `CameraWindowTest`, `CameraWindowGestureTest`.

Version 0.59.0: **full review of features and tests**. Every feature was gone over case by case and exercised in JVM tests; the defects found are fixed, each with a test that failed before.
- *Resume after a recharge during mowing*: the tracking pose estimate restarts from scratch after leaving the base (calibration kept). It used to confirm a wrong heading of about 150°: pivot in the wrong direction, then a "44 cm slide in the base safety zone" stop.
- *Bumper contact under the collision lock* (self-check 25): the stop is confirmed despite the lock, which the back-off then clears; mowing no longer stops with "Robot protection active" before the back-off.
- *Move to point*: the obstacle saved on contact is placed in front of the stopped position; it could overlap the chassis and prevent any back-off.
- *Station observed while charging*: the base is only moved beyond 5 cm or 5°, and only a position received after charging starts counts. RTK noise changed the map on every report (start refused with "The route must use the connected robot's map", resume refused with "Re-prepared route differs") and, on re-docking, the approach position was taken for the station (23 cm, heading off by 50°). Map cache written off the main thread.
- *Gateway*: an impossible Bluetooth scan (Bluetooth off on the gateway) is passed on to the pilot with its reason, without falling back to direct Bluetooth (before: empty list). A refused connection (wrong code, version, too many attempts) no longer leaves "Pilot connected" displayed without a pilot.
- *Weather*: changing the garden position starts from scratch; the radar and the "rain ending" state of the old garden are no longer reused, even if the change happens during a refresh.
- *Mammotion account*: "email or password refused" and "network unavailable" instead of raw codes.
- *Accelerated simulation*: every departure and return crossed during a playback step is written to `simulation_transit` (at ×300, only the base exit and the end were).
- *Home server*: an integer too large for a float, an empty body and a non-integer version are refused with 400 "Invalid snapshot"; a database error returns 503 on every route instead of a dropped connection; a malformed `--code` no longer creates an empty database.

Tests: 307 new tests (246 JVM, 56 home server, 5 firmware). End-to-end bench for `RobotBle` (LUBA 2 robot simulated in virtual time, at the BluFi level, injection point `RobotBle.linkFactory` reserved for tests): 75 scenarios of real mowing, STOP, safety, manual control, blades, incidents and tests; `RobotBle` coverage from 2 to 80%. Account and cloud simulated locally, weather service without Internet, local notifications, foreground services (gateway, link, relay), storage, camera, simulation session, map and history. Home server: 13 → 69 tests; ESP32 firmware: 18 → 23 tests (safety stop 100% covered). Measurable coverage, Robolectric included: `-PlubaCoverage` then `:app:lubaCoverageReport` (see CONTRIBUTING).

Version 0.60.0: **local map corrections**. Map sheet → **Correct the map** opens a full-screen editor that fixes defects in the Mammotion map without modifying it: a layer saved on the phone, applied to the map throughout the app (preview, planning, simulation, local mowing, no-go checks), never sent to the robot or to the map cache. Tools on a zone or a no-go zone: **Points** (move, insert, delete), **Edge** (drawn line that replaces part of the outline), **Shape** (square, circle, triangle to add or remove, resized and rotated), **Offset** (±1 m); additions: **Drawn no-go**, **Shape no-go**, **Obstacle** (typed circle). Each correction is an independent geometric difference: list with a toggle, View, Edit, Delete (with Undo) and Restore all; holding 👁 shows the original. Enlarging a zone is allowed and flagged ("outside the Mammotion outline"), Mammotion no-go zones remain editable but cannot be deleted, and cut, crossed or holed results are refused with their reason. Base, manual accesses and heatmap stay attached to the Mammotion map (`RobotMap.mammotionShapes`); corrected zones carry a ✎. See [map.md](docs/features/map.md#correcting-the-map-local-corrections). Test: `MapCorrectionsTest` (including planning on the corrected reference map).

Version 0.60.1: **GATT errors through the gateway** (log from 2026-10-16). A keep-alive synchronization confirmed in 1.8 s by the gateway during recharge (Wi-Fi delay, fast Bluetooth) was declared a "GATT timeout" and stopped mowing: through the gateway, keep-alive writes (synchronization, reports, RSSI) now get 5 s, since the gateway itself closes its Bluetooth link after 3 s without an answer; setpoints, STOP and blades keep 1.5 s during a mission. The failure message names the write and its wait, and the gateway's tracking stops with a precise cause ("BLE interrupted:" link closed, write refused, write unconfirmed for N s, queue full) instead of "BLE interrupted or queue full". See [ANDROID_GATEWAY.md](docs/ANDROID_GATEWAY.md) and [gateway.md](docs/features/gateway.md). Tests: `KeepaliveLossTest` (delays), `GatewayLinkProblemTest`.

Version 0.61.0: **resume of any interrupted task**. The resume point, so far reserved for mowing with blades running, is saved for every tracked route: blades-stopped run, signal survey, border following and trial mowing (painted zone). After a STOP, a link loss, closing or restarting the app, the map shows the task ("Border following interrupted · 40% covered"…) and **Resume** restarts from the point reached; supervised tests are re-prepared identically (obstacles without presumed ones, painted blade zones saved, shared re-preparation `RoutePlanning.resume`). The **move to point** keeps its destination: "Move to point interrupted" offers to resume it from the robot's actual position or to abandon it. A single saved task per robot, the new one replacing the old one (flagged before departure). See [mowing-resume.md](docs/features/mowing-resume.md) and [MOWING_RESUME.md](docs/MOWING_RESUME.md). Tests: `MissionTaskResumeTest` (reference map), `PointResumeTest`, `RobotBle` benches (blades-stopped run resumed, move to point resumed and abandoned).


Version 0.62.0: **gateway loss during docking** and **readable map during an incident**. Log from Oct 16 at 16:28:54: robot in Mammotion docking in front of the base, gateway Wi-Fi at −73 dBm, 2 s of silence: the link, held during charging but not during docking, was declared lost, mowing interrupted at 60% and never restarted even though the robot had docked. Docking now holds the link (waiting up to 1 min for a fresh state during a drop) and, if it drops anyway during the recharge cycle (return, docking, charging), mowing **resumes by itself** once the robot is charging and the link is back (`DockResume`, 3 attempts within 15 min, otherwise an alert). Interface: the **Mowing interrupted** panel becomes compact (only Resume as a button, Abandon as a link, Unblock and Resume further on under "⋯"); with an incident panel, the stopped mowing bar (duplicate progress) and the layer bar are hidden; the **travel speed** slider leaves the map for the mowing details; the mowing bar shows **Recharge n/total**. See [mowing-resume.md](docs/features/mowing-resume.md), [real-mowing.md](docs/features/real-mowing.md) and [MOWING_RESUME.md](docs/MOWING_RESUME.md). Tests: `DockResumeTest`, `MowingLiveStatsTest`.

Version 0.63.0: **frontal border test** (Service → Obstacle tests → Border). The robot overshot at pass ends: the recorded outline is the side of the chassis, but it is the front that faces the limit at a pass end. The planner already stops passes further away than the lap (bumper 16 cm from the outline with the 5 cm margin); the test measures what happens on the ground. Choice of an outer border or a no-go zone, positioning facing the point nearest the robot, slow advance up to the point where passes stop, visual check ("Pass end OK" / "Too far"), then advance until bumper contact, the reported edge or the bumper 15 cm beyond the outline. Summary: bumper measured at the pass end, position of the observed edge relative to the outline, actual reserve of the bumper and of the corners when pivoting. No obstacle is created on contact. See [obstacles.md](docs/features/obstacles.md#frontal-border-test-0630). Tests: `BorderFrontalTest` (including pass end identical to `CoveragePlanner`), `BorderFrontalBenchTest` (simulated robot: pass end, wall contact, no edge, STOP during positioning).

Version 0.64.0: **map rendering inspired by the Mammotion app**. Light gray background, pale green flat zones surrounded by a green outline (drawn after all the fills: a shared limit stays a sharp line), flat ochre no-go zones without hatching or edging, passages as a gray band dotted with white, no more shadows or gradients. Passes and border laps in white; border laps (preview, mowing map, live map) are drawn on a lighter band than the passes, so the margin kept along the outer limits and around no-go zones reads as a light edging. **Base safety zone** drawn: gray disc edged in white with the radius actually excluded from routes (planner unchanged, ≈ 1.05 m for a 1.5 m approach), as soon as the docking axis is known; station marked by a round badge with a lightning bolt when it is smaller than 20 dp on screen. Map sheet legend updated (safety zone added). The history keeps orange for the planned route. No margin, distance or planning rule changed. See [map.md](docs/features/map.md#reading-the-map). Screenshots: `UiShotsMapFxTest` (base up close and from afar, dark theme).

Version 0.64.1: **GitHub publication preparation, second pass**. The Mammotion product photos on the home screen and the Service tab are looked up by name: absent from the public repository (Mammotion's rights), they give way to the project's illustration without breaking the build, and the model name is still shown (`RobotModelImageTest`). Documentation screenshots show the illustration. No mowing, route or safety behavior changed.

Version 0.64.2: **resuming a mowing session after re-docking**. On return to the base, the station observed while charging (RTK noise, docking axis taken during the final approach) replaced the transmitted base from a 5 cm or 5° difference: the re-prepared route changed and the resume was refused ("Re-prepared route differs" or "Link inaccessible"), for example for a mowing session interrupted by the end of the working hours. The save now keeps the base from the start, and the resume reuses it as long as the station has not moved by more than 25 cm or turned by more than 15°; beyond that, the resume is still refused. Older saves resume on the current base, as before. The resume bench goes through the app's path (`RoutePlanning.resume`), which removes a flaky test (`RobotBleIncidentsTest`). Tests: `MissionResumeBaseTest`, "station re-observed on re-docking" scenario. See [mowing resume](docs/features/mowing-resume.md). No margin, distance or planning rule changed.

Version 0.64.3: **documentation ready for publication**. The production engine is described in a single document, [ENGINE.md](docs/path-planning/ENGINE.md): single engine, continuous mowing, nearest start, sweep bar. Development reports (audits, plans, measurement campaigns) are grouped outside the public documentation. Weather requests identify themselves as "DumbyLuba". Documentation screenshots are regenerated from the current version. No mowing, route or safety behavior changed.

Version 0.65.0: **English project, bilingual app**. The interface is in English by default and in French when the
phone language is French: every user-facing text, including messages built outside the UI (planner refusals,
tracking stops, gateway errors, notifications), goes through `tr("English", "Français")` (`fr.luba.poc.i18n`), and
numbers and dates follow the same language (`I18n.locale`). The 664 robot error codes carry English and French labels
and advice (upstream PyMammotion English texts). Texts matched by the code (refusal prefixes, interruption reasons,
saved obstacle kinds) are recognized in both languages, so data saved in French keeps working; values stored or sent
between phones keep their original form and are translated when displayed. Code comments, test names, documentation,
firmware, home server (bilingual web page) and tools are in English; documentation pages, feature pages, screenshots
and 3D-printed part files have English names. Unit tests run in French (`dumbyluba.lang=fr`), documentation
screenshots in English; `-PtestLang=en` runs the suite in English. No mowing, route or safety behavior changed.

Version 0.65.1: **interface wording polish**. An unknown gateway Wi-Fi signal (Android reports -127 dBm) is no longer
shown as a measurement, and an unknown gateway battery reads "unknown" instead of "unknown · on battery". Plurals
follow the interface language ("0 incidents" in English, "0 incident" in French). Shorter English labels: "Outer
margin", "Edge margin" ("10 cm from the edge"), "Cutting passes", "Blade status" ("not reported yet" until the robot
reports it). The rain sensor line no longer shows an internal protocol name. "Position published by the robot" no
longer repeats "(robot)". English texts use US spelling throughout. Tests: `FormatPluralTest`,
`GatewayHealthDisplayTest`.

Version 0.65.2: **documentation audited against the code**. Every feature page, technical document, README and index
was checked against the current app: outdated labels, menu paths, values and behaviors corrected, missing features
added with their controls, ranges, defaults and safeguards (for example following the robot on the map, the Local
mowing sheet, the correction editor details, the Language section, the relay and home-server limits, the ESP32 web
pages), and historical documents marked as such. App fixes found during the audit: an unknown Wi-Fi signal (-127 dBm)
is ignored everywhere, including robot telemetry and signal surveys; the Me note lists what the Mammotion account adds;
the collision message points to Service → Obstacle tests; relay storage errors are bilingual; the report period row
mentions the 200 ms rate during routes and tests; the mount cap part file is named `04_mount_cap.stl`. A timing-sensitive
back-off test now waits for the stop instead of a fixed delay.

Version 0.66.0: **language choice in the app**. Me → App → Language offers System / English / Français. "System"
(the default) keeps following the phone language; English or Français applies to the whole app, including
notifications and messages built by background services, whatever the phone language. The choice is stored in the app
preferences and loaded when the process starts; changing it rebuilds the screen at once, keeping a mission in progress
and the robot link.

Version 0.66.1: **GitHub release packaging**. The release variant gets its own permanent identifier,
`io.github.cleborgne_pro.dumbyluba`, and is signed with the project release key: the published APK installs next to
the builds made from source (debug and `fold`, `fr.luba.poc`), which keep their data. Each release provides the signed
APK, the ESP32 gateway firmware for Wi-Fi updates, a full image for the first USB install, `release.json` and
`SHA256SUMS`. The README explains how to install from GitHub or with Obtainium.

Version 1.0.0: **first public release** on GitHub, published as a single commit. Same app as 0.66.1: the signed APK
(`io.github.cleborgne_pro.dumbyluba`) installs next to the builds made from source, and the release also provides
the ESP32 gateway firmware for Wi-Fi updates, a full image for the first USB install, `release.json` and `SHA256SUMS`.
The project is still tested on a single LUBA 2 AWD: see the project status in the README.

Version 1.0.1: **real robot photos back** in the published app and the public repository. The Mammotion product
photos of the five named models (LUBA AWD, LUBA 2 AWD, LUBA 3 AWD, LUBA mini AWD, LUBA mini 2 AWD) are shown again on
the home screen and at the top of the Service tab of the GitHub APK, instead of the project illustration, and the
documentation screenshots show them. They remain Mammotion's property (THIRD_PARTY.md) and stay until a removal
request; the illustration is still used for unknown models and would replace the photos if they were removed.

Version 1.1.0: **every Mammotion mower recognized, read-only mode for the models that are not validated**. The scan
(direct Bluetooth, Android gateway) and the Mammotion account now list every Mammotion mower (`Luba…`, `Yuka…`,
`Ezy-…`, `Kumar…`, `Maston…`; pool cleaners and RTK stations excluded), and the Yuka family is recognized. Only the
LUBA 2 AWD (`Luba-VS…`) is validated for control: any other model connects in **read-only mode**. A last barrier in
the Bluetooth send (`ReadOnlyPolicy`) lets through only an explicit list of read and stop commands (zero speed,
blades off, telemetry, map, error and self-check queries, camera) and drops everything else, logged as
`read_only_refused`; routes, autonomous tracking (also refused by the Android gateway for a known name that is not
validated), the native return and the firmware update through the account are refused before they start, and the Service tab shows a *Read-only mode* note under the robot card. The existing `Luba-VS` checks of the
tests and mowing now share `ModelSupport`. New page [supported models](docs/features/supported-models.md) with the
compatibility table, a *Model compatibility report* issue form, and README, CONTRIBUTING and legal mentions updated
(Mammotion, LUBA and Yuka trademarks, independent project). The ESP32 gateway firmware is unchanged and still lists
only `Luba…` names.

Version 1.1.1 (162): **map read by itself when the connected robot has none**. After a new installation (GitHub APK
next to the development build) or a cleared cache, the robot connected through Bluetooth or the gateway had no map:
the Mammotion account map, read successfully, stayed hidden because the account map is only shown without a robot
link, and the map remained empty. Once telemetry is received, a robot without any known map now has its map read over
BLE automatically, once per connection (`map_auto_read` event), silently skipped while a route, a mission, manual
control or a test is running; *Read the robot map* stays available.

Version 1.1.2 (163): **robot map read from the pilot through the gateway, from the empty map**. With the pilot
connected through the gateway and no map on the phone, the map stayed empty and the Bluetooth reading was only in
the *Map → Map source* sheet. An empty map now shows a *No map on this phone* panel with **Read via the gateway**
(the gateway reads the map over Bluetooth and relays it to the pilot), or **Read the robot map** in direct
Bluetooth, and **Account map**, with the reading progress; the home screen offers the same action under *MY MAP*.
The reading is refused while a route, a mission, manual control, a test or a simulation is running.

Version 1.1.3 (164): **camera and cloud kept working when the Mammotion session is revoked**. Signing in with the
same account elsewhere (the published build and the Fold build installed side by side, or the Mammotion app)
revokes the session and its refresh token: the next video token request was refused, the app signed the account out
and the camera showed "Sign in to your Mammotion account (Me tab)". When the refresh is refused, the app now signs
in again by itself with the saved credentials and replays the request; it still asks to sign in after an explicit
sign-out, without saved credentials or if they are refused, and keeps the session on a network failure.

Version 1.1.4 (165): **back-off after a contact kept on its line, resume next to a border**. On Oct 19 in Fosse, a
wheel slipped during the 80 cm back-off after a bumper contact: the robot turned from 90° to 55°, drifted 14 cm
sideways towards the border and the mowing stopped ("Back-off deviation >12 cm"); "Resume" was then refused
("Link unreachable: Fosse → Fosse") because the robot's chassis overlapped the border. The back-off now holds its
heading: beyond 8° of error, the robot pivots in place back towards its line, then reverses again. A deviation that
still exceeds 12 cm no longer stops the mowing: the robot is brought back like after a trajectory exit. A robot
whose chassis overlaps a border can leave straight ahead when this only moves it away from the border (start,
resume, Fold and gateway tracking).

Version 1.1.5 (166): **automatic resume next to a border after a pivot**. On Oct 19 at 14:50 in Fosse, the robot
published the collision lock (state 20, protection 25) on a single report during a 150° pivot at the end of a pass,
which had slid it 24 cm towards the border; no contact code followed and the protection cleared after 3 s. The
automatic resume then stopped the mowing with "Back-off impossible: chassis outside the zone along the whole trail
within 100 cm behind the robot": after the pivot, the travelled trail was ahead of the robot, and the straight escape
ahead added in 1.1.4 was only used by the manual "Resume" (which did leave from the same pose with a 30 cm escape).
The automatic resume after a trajectory exit or a protection (`DriftRecovery`, Fold, and the obstacle simulation)
now falls back on that straight escape ahead when no back-off along the trail brings the chassis back inside; the
link must start with the escape, which is only accepted if it moves the chassis away from the border.

Version 1.2.0 (167): **route tracking quality in the task history**, to validate autonomous tracking by the gateway on
the robot. Each task records how its route was tracked (pilot phone over direct Bluetooth, pilot phone through the
gateway relay, or gateway on the robot) at the start and at each resume, and how many route trackings were handed to
the gateway. The task detail gets a **Route tracking** section: deviation of the positions recorded with the blades
running from the cutting stripes prepared at start (median, 95 %, max), positions beyond the 30 cm tracking limit,
and holes of more than 15 s in the received positions (Wi-Fi or link lost). A mowing tracked by the gateway can thus
be compared with the same zone tracked from the Fold. Simulated reference mowing: median 1 cm, 95 % 12 cm, max 29 cm.
See [mowing history](docs/features/mowing-history.md#route-tracking-quality-since-120) and
[autonomous gateway](docs/AUTONOMOUS_GATEWAY.md#to-validate-on-the-robot).

Version 1.3.0 (168): **gateway fallen off the robot detected, robot stopped, alert with the phone's position**. During
autonomous tracking, the gateway reads its Bluetooth signal to the robot every second. Lying on the robot it is strong
and steady (−24 dBm); fallen on the lawn it fades as the robot drives away. Three readings 15 dB below the learned
level with the robot at least 1.5 m from where the signal was last normal stop the robot (blades OFF, zero speed),
before it comes back over the phone with its blades. The pilot raises a critical **Gateway fell off the robot** alert
with the position where the phone most likely lies and shows a **Gateway** marker on the map. A Bluetooth loss
while the signal was already falling gives the same alert marked "probably". The usual level is only learned while
the robot drives 3 m with a steady signal of −50 dBm or better, so a phone left on the ground on purpose is never
taken for a fall. See [gateway](docs/features/gateway.md#autonomous-tracking-android-and-esp32-gateways) and
[technical detail](docs/AUTONOMOUS_GATEWAY.md#gateway-fallen-off-the-robot-130).

Version 1.4.0 (169): **zones recorded by driving, beyond the Mammotion map**. Manual control → **Record by driving** (also Map
sheet → *Local corrections*): the robot is driven with the joysticks along a new **zone**, **passage** or **no-go
zone**, like in the Mammotion app, with the trace drawn on a map above the joysticks (RTK FIX positions of the centre
only, 200 ms reports, pause, erase the last meter, closing within 1 m of the start). Nothing is written to the robot:
the shape is saved as a local correction (`zone` and `passage` types in `map-corrections.json`) and joins the single
map used everywhere, so a **DumbyLuba zone** is chosen, previewed, simulated, mowed and resumed like a Mammotion zone,
and a **DumbyLuba passage** connects zones for every move (links, return to base, move to a point). A recorded zone is
the centre trace grown by half the chassis width (outer side of the chassis, like a Mammotion boundary), a no-go the
trace shrunk by half the width; an outline overlapping a zone becomes either a new zone (outside part only) or an
enlargement of that zone; an unreachable zone, passage ends outside the zones and straight joins without FIX are
flagged. On the map, a DumbyLuba zone has a dashed outline and "· DL" after its name, a DumbyLuba passage a green
band, and every surface beyond the Mammotion boundaries (DumbyLuba zones, enlargements) is hatched in orange; the
task settings recall the area concerned before each mowing, mowed under the user's responsibility. See
[recording by driving](docs/features/manual-control.md#recording-a-zone-a-passage-or-a-no-go-zone-by-driving) and
[Mammotion zones and DumbyLuba zones](docs/features/map.md#mammotion-zones-and-dumbyluba-zones).

Version 1.5.0 (170): **move to a point beyond the mapped zones**. The robot and the destination of a move to a point
may now lie outside the zones: a robot left at the edge or outside of the map (after a recording by driving, for
example) or a destination tapped beyond a boundary or along it, inside the 50 cm reserve, used to be refused ("Place
the robot inside a mapped zone", "Choose a point inside a mapped zone", "Robot outside the navigable surface",
"Destination too close to a limit or an exclusion"). The part outside the zones is a straight section from the nearest
point of the navigable surface (at most 30 m without a map per move, kept away from the no-go zones and saved
obstacles), drawn in orange dots over the route; the panel gives its length with a warning (no border check, wall,
pool or slope unknown there) and requires a second box, **I have checked that the dotted section is clear and safe**;
the start raises the **Move beyond the mapped zones** notification. The section opens a ±0.9 m corridor in the surface
of the planner, so the footprint checks, the tracking from the Fold or by the gateway, the recoveries and the path
recomputed after a contact work there unchanged. The map route test and the obstacle tests keep the strict rule. See
[beyond the mapped zones](docs/features/station-and-moves.md#beyond-the-mapped-zones).

Version 1.5.1 (171): **moves leave the base in a straight line first**. A move to a point started with the robot on
its base turned on the spot right away, next to the station. Every move (move to a point and its resume, navigation
test, cutting test while moving) started on the base or inside its safety zone now first leaves in a slow straight
line to the link point in front of the base, with the same exit as mowing routes (shared `straightDockExit`: 10 cm
corridor, heading checked at rest, 60 s, charging contact released; run by the gateway when it is on the robot), then
follows a path computed from that link point. The preview draws the exit and the panel recalls it. Paths of moves go
around the base safety zone and take the manual accesses into account; a destination inside the safety zone is
refused, as are the obstacle bypass and the frontal border test started on the base. See
[leaving the base first](docs/features/station-and-moves.md#leaving-the-base-first).

Version 1.5.2 (172): **unlocking a robot stopped beyond the mapped zones**. After a move to a point beyond the map,
the robot published self-check 25 and stayed stuck: **Clear** (30 cm back-off) was always refused, because the back-off
was checked against the zone borders only and ignored the trace of the move. The trace of a move to a point is now
used, and its last 3 m driven outside the zones open a ±0.9 m corridor for the back-off (no-go zones and obstacles
kept, borders unchanged inside the zones); the back-off after a bumper contact during the move uses the same corridor.
Without a trace beyond the map, the refusal says so. See [collision lock](docs/features/safety.md#collision-lock-self-check-25).

Version 1.6.0 (173): **easier gateway setup**. The pilot page lists the gateways announced on the Wi-Fi by phone
model (group *Gateways on this Wi-Fi*; Android gateways now announce themselves as "DumbyLuba passerelle · *model*",
the ESP32 is shown as "ESP32"), and a tap fills the address. The code typed on the pilot is kept apart from the code
this phone shows as a gateway (a single code used to serve both, so typing another gateway's code replaced it; a
pilot's code is carried over once). In direct Bluetooth, a gateway found on the Wi-Fi now comes with a **Use this
gateway** button that switches to control via that gateway. The gateway's **Battery** button asks Android directly for
the exemption. The Android gateway announces its app version on connection: the pilot shows "gateway 1.6.0 · this
phone 1.6.0" and advises the same version on both phones, and a protocol mismatch names both versions. Development
tools are hidden until they can work (wireless debugging group only once the adb permission is granted, no adb command
under "Keep this phone silent"), and the last device names of the development setup ("Fold", "Redmi") are gone from
the interface. The documented setup drops the robot selection on the gateway phone: the robot chosen from the pilot is
held and remembered by the gateway. See [gateway](docs/features/gateway.md#setup-with-two-android-phones).

Version 1.7.0 (174): **gateway pairing by QR code and a home screen for the gateway phone**. The phone mounted on the
robot now opens on **Gateway on the robot** instead of the map: the pairing QR code with its code and Wi-Fi address
(replaced by "Pilot connected" once a pilot is there), the robot held and the pilot, and what this phone still needs
(Bluetooth, Wi-Fi, battery exemption, "Do not disturb"), each with a **Fix** action opening the right Android screen,
plus a placement tip and **Gateway settings**. On the pilot, **Scan the gateway QR code** (Service → Wi-Fi gateway,
CameraX preview and ZXing decoding on the phone) fills the address, port and code and tests the connection at once;
the robot then connects through the gateway on its own. The QR code is a `dumbyluba://pair` link: opened from another
app, it asks **Use this gateway?** and changes nothing before confirmation (robot disconnected). The gateway page can
also show the QR code. New permission: camera (optional, the code can still be typed). See
[pairing QR code](docs/features/gateway.md#pairing-qr-code) and
[gateway home screen](docs/features/gateway.md#gateway-phone-home-screen).

Version 1.8.0 (175): **Service → Check the setup**. A new page checks, link by link, the chain from this phone to the
robot for its role and offers the fix of each point: as a pilot, this phone's Wi-Fi, the gateways announced, the
connection to the gateway (code, answer time), the versions of both phones, the gateway phone's health, the robot seen
by the gateway's Bluetooth (a search asked without opening the robot link, or the live link when the robot is already
connected), the robot link, the **placement of the gateway** on the robot from its Bluetooth signal (−50 dBm or better
expected), the **Wi-Fi at the base** while charging and the command cutoff test; in direct Bluetooth, the permission,
the robot in range and the advice to use a gateway; on the gateway phone, its service, Bluetooth, Wi-Fi, battery
exemption, "Do not disturb", the robot held and the pilot. A robot that is not found is now named with the likely
cause ("Luba-VS… does not advertise: … connected to the Mammotion app, another phone or a gateway"), also at the end
of a search. New page [getting started and setup check](docs/features/getting-started.md).

Version 1.9.0 (176): **first-launch assistant and "Before the first mowing"**. A fresh installation opens, after the
intro, on **Welcome to DumbyLuba**: "I control the robot with this phone" (Bluetooth and notifications asked
together, then **Scan the gateway QR code** with the connection tested at once, or direct Bluetooth for now, then
**Check the setup**), "This phone goes on the robot" (permissions, gateway started, battery exemption and "Do not
disturb", then its QR code), "Just a test next to the robot" (permissions, automatic connection) or "Explore without a
robot" (demo map); every page can be skipped. The home screen of the pilot then shows **Before the first mowing**, the
six steps of the quick start with their progress (robot connected, setup checked, map read, command cutoff tested,
manual control, route followed with blades stopped), each opening its page, until all are done or the list is hidden.
Installations updated from an older version see neither. See
[getting started](docs/features/getting-started.md#first-launch-assistant).

Version 1.10.0 (177): **two roles instead of three**. Service → Wi-Fi gateway now offers **Pilot** or **Gateway**: the
gateway is an option of piloting rather than a role of its own. In Pilot, group *Gateway on the robot* says "No gateway
paired: direct Bluetooth…" until one is paired (QR code, or **Find and test** succeeding, which turns it on), then
offers **Go through the gateway** (off: direct Bluetooth only, the pairing kept) and **Forget this gateway**. Leaving
Gateway for Pilot goes through the paired gateway if there is one. Behaviour is unchanged: "Direct Bluetooth" and
"Control via the gateway" are still the two states of a pilot, with the same direct Bluetooth fallback while the
gateway does not answer. The Service hub shows "pilot · direct", "pilot · gateway" or "gateway". See
[roles](docs/features/gateway.md#roles).

Version 1.11.0 (178): **self-check 25 ignored beyond the mapped zones**. Driven beyond its zones, the robot publishes
self-check 25 without any contact, which stopped the move to a point and then refused the joystick. For the blade-OFF
moves (joystick, move to a point tracked from the Fold or by the gateway), 25 is ignored while the robot stands beyond
the zones (or less than 35 cm inside them) with bumper and lift clear; the "Robot stuck" panel gives way to a note. A
real contact (bumper, code -1014) is still handled; inside the zones and while mowing, 25 stays the collision lock.
See [self-check 25 beyond the mapped zones](docs/features/safety.md#self-check-25-beyond-the-mapped-zones-version-1110).

Version 1.12.0 (179): **record by driving on its own page, redesigned joysticks**. Recording a zone, a passage or a
no-go zone by driving leaves the manual control page for a dedicated page laid out for a folded Fold: the map fills the
screen, zoomed in and centred on the robot, which it follows (heading up on demand, zoom, dragging suspends the
following), the live camera at the top and the joysticks at the bottom with the recording bar (start, pause, erase 1 m,
finish); the result is framed on the map and reviewed in the bottom panel. Opened from manual control or from the map
sheet. The joysticks become single-axis capsules captured anywhere on the pad, with a progressive response beyond the
dead zone (half travel ≈ 26 % of the maximum speed instead of 50 %), haptic notches at each third of the travel and at
the end stop, a knob springing back to the centre, the live output under each pad and a round STOP between them. The
robot guards are unchanged. See [recording by driving](docs/features/manual-control.md#recording-a-zone-a-passage-or-a-no-go-zone-by-driving)
and [joysticks](docs/features/manual-control.md#joysticks-version-1120).

Version 1.12.1 (180): **map of a Luba 2 AWD X (Luba-VP) read to the end**. Its map carries, besides zones, no-go zones
and passages, rectangles of type 25 (vision zones, PyMammotion `VISUAL_SAFETY_ZONE`; 26 is their obstacle sibling):
the reading received all 22 elements in 8 s, then waited for the 60 s timeout ("unsupported types"), was never cached
and started again at each connection, cloud reading included (issue DumbyLuba#1). Types 25 and 26 are now recognized:
the map is complete and cached, the vision zones are drawn like obstacles and avoided by the moves; their meaning is
not confirmed, so the mowing computation stays refused on such a map. Cloud failures now show the MQTT reason
(disconnection, full queue) instead of `IllegalStateException`.

Version 1.13.0 (181): **cutting heights by model, H versions included**. The "H" versions of the LUBA (high cut) go
up to 100 mm: the heights offered and accepted now follow the connected model, 25–70 mm on a LUBA 2 or LUBA 3,
55–100 mm on their H version, 30–70 mm on a LUBA 1 (60–100 mm H), 20–65 mm on a LUBA mini (55–100 mm H). At
connection the app asks the robot for its internal model code (`device_product_type_info`, read-only), the only way
to tell an H version apart (same Bluetooth name and product key), and remembers it per robot; a reported height above
the standard maximum also identifies it. Height sliders, shortcuts, round trip and full travel, height passes, blade
test, walk and routes use that range; the protocol accepts 20–100 mm. Not verified on an H robot yet. See
[cutting heights by model](docs/features/supported-models.md#cutting-heights-by-model-version-1130). The map screen was
brought back under the Dalvik register limit checked before installing (225 to 221), which refused the first 1.13.0
build.

Version 1.14.0 (182): **border types**. Each portion of a zone or no-go boundary can be marked Open lawn, Curb, Wall or Danger
from Map sheet → Local corrections → **Border types**: tap a boundary, tap the other end (shorter part, or **Other
side**) or take the **Whole boundary**, choose the type and validate; a coloured portion tapped can be retyped or
deleted (with Undo). Portions are drawn in the colour of their type over the outlines on every map (route preview
included), kept on the phone (`border-types.json`) and reprojected onto a redrawn boundary within 30 cm, otherwise
listed "to review". No effect on the route computation yet: this is the base of the border strategies. See
[border types](docs/features/map.md#border-types).

**New versions detected in the app**. The published app reads the `release.json` file of the latest
GitHub release (no account, no API call), at most once a day when it comes to the foreground or on demand from Me → About →
**Updates**, and compares its `versionCode` with the installed one. A newer version shows "Version X.Y.Z available ·
open the release" and a green dot on the Me tab; touching the row opens the release page in the browser. Nothing is
downloaded or installed by the app. **Check automatically** (on by default) turns the daily check off. Builds made
from source (`fr.luba.poc`) never check by themselves. On the pilot, Gateway health also asks to update the gateway
phone when it runs an older version than the latest release. See
[new versions](docs/features/interface.md#new-versions).

**Maintenance over Bluetooth and robot perception map**. Service → Robot → **Maintenance** shows the
counters the robot sends over Bluetooth, now requested on every connection without a Mammotion account: distance,
working time, battery cycles and blade hours. **Blades replaced** notes the change on the phone (nothing is sent to the robot,
its counter is not reset); once the chosen interval (100 h of rotation by default, 20 to 300 h) is reached, the
**Blades to replace** alert is raised. The local perception map the robot pushes by itself when it navigates on its
own (seen at the start of the official return to base: a 61 × 31 WebP image, uniformly black) is decoded, shown in
Service → Diagnostics → Sensors and perception and written to the log (`perception_map`). Logs of 2026-10-18 to
2026-10-20 also show that the robot keeps publishing its reports at 1 Hz even when 200 ms is requested, and sends
neither the fast tunnels, nor motion acknowledgements, nor ultrasonic states over Bluetooth: documented in
[sensors probe](docs/SENSORS_PROBE.md#logs-of-2026-10-18-to-2026-10-20-fold-19648-frames-received) and
[protocol](docs/MAMMOTION_PROTOCOL.md#synchronization-and-telemetry). See [maintenance](docs/features/maintenance.md).

**Real coverage**. What a mowing actually mowed is measured from its track: the cutting width (40 cm) swept around the
positions recorded with the blades running, on a 10 cm grid limited to the task zones minus the no-go zones (the
planner's `RasterCoverage` grid), two positions being joined only within the same piece of track. A new **Real
coverage** map layer (on by default, layer bar and Map sheet) draws it over the planned stripes during the mowing,
refreshed every 2 s, then keeps the last mowing shown with its **gaps** in orange (unmowed portions of 0.25 m² or
more, wider than about 30 cm), restored at launch. The mowing bar shows "Covered x %". The task detail gets a **Real
coverage** section (share of each zone, area mowed twice, gaps) and a toggle on the replay map. The gaps are
polygons that the planner takes as a target like a painted area (`CoverageMap.gapArea` → `PaintedZone.prepare`); the
track context now records the task zones. See [real coverage](docs/features/mowing-history.md#real-coverage) and
[REAL_COVERAGE.md](docs/REAL_COVERAGE.md).

**Map screen well under the Dalvik register limit**. `MapScreen` was a single Compose method of about 1,400 lines whose
states and blocks all counted in one method's registers: 222 registers measured on the Fold APK, with 224 as the
refusal threshold of `checkFoldDexRegisters` (above 256, D8 miscompiled it and the map crashed on opening). Its states
are now grouped in a few holders, its parameters are passed to the body as one object (`MapScreenArgs` →
`MapScreenContent`), and the canvas, the header, the side bar, the panels, the sheets and the task pages are named
composables reading those holders. `MapScreenContent` uses 136 registers. No change of behaviour or display: same
states, same saved subset across a configuration change, same screenshots. See
[map code structure](docs/features/map.md#code-structure-and-dalvik-register-limit).

**Sync with the Mammotion app**. Map sheet → *Local corrections* → **Sync with the Mammotion app**: a dedicated page
lists the differences between the corrected map and the Mammotion map stored in the robot (DumbyLuba zones, passages
and no-go zones to create, corrected Mammotion zones and no-go zones to replace), each one with a tick to leave it
out, its distance and duration, and why it cannot be driven when that is the case. It warns that the robot has to
move: the robot only stores what it records while it drives, so for each chosen element it drives on its own, blades
stopped, to the outline, then along it while it records it (APK `startDrawBorder` / `endDrawBorder`; centre half a
chassis width plus 15 cm inside a zone, as far outside a no-go zone). The new element is recognised in the map read
again, a replaced element is deleted only afterwards (elements the robot removes with it are recorded again), and the
corrections the robot then holds leave the phone. Live state on the page: phase, share of the outline recorded,
trail, element states, STOP (recording abandoned, nothing saved). The outline is driven in a new recording mode of the
tracking: no manual mode (it would end the recording), no recovery or bypass (a detour would be drawn into the
element). LUBA 2 only: the read-only barrier now refuses the map writing commands to the other models (it let every
map data command through). Not yet tried on the robot. See [Sync with the Mammotion app](docs/features/map-sync.md).

**Local mode (without Mammotion account)**. Me → **Local mode (without Mammotion account)**: the app sends no request
to the Mammotion cloud (sign-in, robot list, account reading, camera token, native return through the account and
firmware update are refused with "Local mode: Mammotion account not used (Me tab)") and the account entries disappear:
profile card and account map in Me, "Read the map via the Mammotion account" on Home, **Account map** on the empty map
and in the Map sheet, **Camera** in Service, the live camera button and view. The obstacle photo is treated as disabled
(the robot no longer waits for it after the back-off; the encounter is notified "local mode, no photo"). Entering it
deletes the session but keeps the saved credentials; it is refused while a native return or a firmware update is
followed. Map, planning, mowing, return to base over Bluetooth, maintenance and alerts are unchanged. Fix, with or
without the local mode: before the robot link, an empty account map (no account, map not read yet) no longer hides the
cached Bluetooth map and the last known position; the account map is shown only once it has content. See
[Mammotion account](docs/features/mammotion-account.md#local-mode-without-account).

**Sync with the Mammotion app checked end to end**. The simulated robot of the test bench now serves its map over BLE,
records its own positions between "start drawing" and "end drawing" (states 31/32/34), leaves the recording if it
receives the manual mode, saves, cancels and deletes elements (with the no-go zones attached to a deleted zone): the
real `RobotBle` drives it through whole syncs, including from the charging station. The bench found and the sync now
fixes: moves started before the robot was READY again after the previous one (refused), and a wait for READY that would
have refused to leave the charging station (state 15, now accepted as by a move to a point); arrival facing the boundary of a no-go zone (nose inside it: move
refused) — the robot now stops 40 cm (then 25 cm) away and joins the outline in a straight line at a shallow angle,
before recording; corners pivoted in place where the envelope leaves the safe surface — corners rounded to the pivot
radius like the border laps, tight curves turned into chords the tracking pivots at; a margin of 8 cm too thin for the
check after a pivot — 15 cm now; outlines allowed inside the station safety zone where the moves refuse to go. Also:
recording speed capped at about 0.19 m/s, explicit save of the mapping (`todev_save_task`, APK `saveTask`) when the
element is missing after the end of the recording, then one more reading.

**Anonymized log exports**. Export all (ZIP), JSONL log and the ZIP exports of the test pages now remove
personal data before writing, so that the file can be attached to a public ticket as is (GitHub issue #1): robot
names (model prefix kept, stable pseudonym per export), RTK base number, latitude/longitude, Wi-Fi names and
passwords, IP and MAC addresses, mobile network data (IMEI, IMSI, ICCID, APN), device keys and ids, e-mails, tokens,
names of the other Bluetooth devices of the phone; received raw BLE frames and raw ZMQ messages are removed (their
decoded form stays), obstacle photos are left out, `ANONYMIZED.json` lists the replacements. Map and positions stay in
the robot's local frame. **Raw archive (not anonymized, with photos)** on the Logs page keeps the previous export. See
[Anonymized export](docs/features/logs-and-data.md#anonymized-export).

**Full journal of each mowing session**. Each task of the history now carries a list of **typed, timestamped events**
(start, resume, return to base, recharge, obstacle, bumper contact, obstacle bypassed, blockage, lift, robot error,
STOP, link lost / restored, end), with the robot position, the battery and a few raw values, shown in the new **Task
journal** section of the task detail. Each recorded position also keeps the last speed command written by the phone,
the speed measured between positions, the RTK status, the satellites and the link state (track format 2; format 1
tracks stay readable). Size stays bounded: raw positions are compressed at the end of each run, 12 MB of positions and
512 KB of events per task, 64 MB for all tasks (oldest first), 40 tasks. **Export all (ZIP)** and the raw archive now
include a `tasks/` folder: every task record, and per task its context and events (JSON, anonymized like the reports)
and its positions (CSV). See [Mowing history](docs/features/mowing-history.md) and
[Logs and data](docs/features/logs-and-data.md).

**Mowing Score**. The end-of-mowing report and the task detail now show a score out of 100 that explains itself:
coverage (real coverage when measured, route progress otherwise), overlaps, pivots beyond those of the prepared
route, reversing beyond what leaving the base needs, and incidents of the task journal, each with its measured value
and the points it takes off. **Compare two mowings** on the Task history page shows two mowings side by side
(settings, duration, recharges, battery, score factor by factor). See
[Mowing Score](docs/features/mowing-history.md#mowing-score).

**Incident Black Box**. While a task runs, the phone keeps a sliding memory of the last minute (robot state, every
command written, app log events, link state); each incident of the task journal (obstacle, bumper contact, blockage,
lift, robot error, STOP, link lost) freezes a black box with the 45 s before it and the 3 s after (incidents less than
10 s apart share one box, 30 boxes per task). The task detail lists them in a **Black Box** section (state at the
incident, robot every 2 s, last commands, log), they are exported with the logs, and the replay jumps from incident to
incident (**Previous incident** / **Next incident**, or a tap on an incident of the journal or **Show in the replay**).
See [Mowing history](docs/features/mowing-history.md#replay-of-the-actual-route).

**Return reserve ("Never Die Outside")**. Far from the base, the robot no longer waits for the low threshold: it
heads back as soon as its battery nears the estimated cost of the return (distance × detour of the real return path,
docking and energy margin included) plus a **return reserve** set in the task settings (5 to 30 %, 10 % by default,
never above the low threshold), then makes the same choice as at the low threshold (finish then go home, or
recharge). The threshold in force is shown next to the battery and sent to the gateway with each tracking job; log
`route_return_reserve`. The simulation applies the same rule: on the reference map, every zone with a short runtime
ends at the base with at least the reserve on each arrival. See
[Return reserve](docs/features/real-mowing.md#return-reserve-never-die-outside).

**Leaving the base with the chassis overlapping the free surface**. When the robot sits on its station with part of
its chassis beyond the free surface (learnt obstacle or no-go zone close behind the base, RTK offset of the charging
position), every exit stopped at the first step with "Sortie de station hors enveloppe sûre". The exit, run by the
gateway or by the phone, now applies the rule already used for a robot overlapping a border: it goes on while the
remaining straight exit only moves the chassis away from what it already covers and ends inside the free surface (log
`route_dock_exit_overlap`); forbidden ground ahead in the corridor still stops it. The refusal now gives its cause and
the pose (position, distance from the base).

**Obstacles that could not be deleted**. Deleting a saved obstacle now also dismisses the bumper contacts recorded at
its place: before, the same contacts made it come back at once as a presumed obstacle, still avoided by routes (and
by the base exit when it sat in front of the station) with no way to delete it. A presumed obstacle can be dismissed
as a whole (**Dismiss** in Difficulties, **Dismiss this presumed obstacle** in its sheet on the map) instead of contact
by contact, and the sheet of a contact covered by a saved obstacle opens that obstacle (**Open the saved obstacle**)
so that it can be resized or deleted. The deletion dialogs say how many contacts will be dismissed.

**Gateway health display**. The Service tab's robot card shows the gateway on the robot as measures instead of a text
line: battery, Wi-Fi with signal bars and quality, rate and temperature side by side, and the first warning in an
orange band. The Wi-Fi gateway page (pilot and gateway phone) shows four tiles (battery and Wi-Fi with a gauge,
temperature, heating) and the phone states as coloured pills. See
[Gateway health](docs/features/gateway.md#gateway-health).

**Charging station: only the useful action**. The **Charging station** dialog follows the charging contact: robot on
its base, only **Leave the station** is shown (with a note on the straight exit and a supervision box about the exit
in front of the station); robot away from the base, only **Recharge**. Without a recent report (Bluetooth older than
15 s, no link), both actions stay offered and the route still checks the contact. Through the Mammotion account, a
robot already on its base no longer offers **Recharge (native Mammotion)**: "Robot on its base: no return needed." See
[Charging station](docs/features/station-and-moves.md#charging-station-robot-connected).

Version 1.15.0 (183): **No-Stop zones of the Luba 2 AWD X and model trial**. Type 25 map elements of a Luba 2 AWD X
are the **No-Stop zones** of the Mammotion app: the robot keeps going there even when its vision module detects an
obstacle (the bumper still stops it). They are now ordinary ground: neither avoided by moves nor refused by the
mowing computation, drawn with a light blue tint and a dashed blue outline. Type 26 (vision obstacle zone, never
observed) is still avoided and still refuses the computation. A map holding these types is now read back from the
local cache (it was written but refused on reading, so read again at every connection). See
[vision module zones](docs/features/supported-models.md#map-of-a-luba-2-awd-x-vision-module-zones).

**Model trial**. The owner of a model in read-only mode can arm, from Service, a 30-minute trial for the connected
robot only, after three confirmations (next to the robot, flat open ground, physical STOP within reach). It opens the
three tests needed to validate a model, and nothing else: the command cutoff test, the joystick bounded to low speed
(≈ 0.3 m/s, ≈ 15 °/s) and the blade test while stationary. Routes, mowing, moves, return to base, gateway tracking,
cutting height and map writing stay refused, at the entry points and by the Bluetooth barrier, which only adds the
bounded motion, manual mowing and knife commands during the trial. The trial ends with its button, at disconnection,
after 30 minutes or for another robot, and is never saved. See [model trial](docs/features/supported-models.md#model-trial).

**LUBA 2 AWD X series unlocked**. `Luba-VP…` robots leave read-only mode and get every control of the LUBA 2 AWD
(motion, blades, routes, mowing, gateway tracking, map writing): same platform and firmware as the validated LUBA 2,
connection, map, camera and STOP checked on a 3000X (DumbyLuba#1). Not driven by DumbyLuba yet: run the command cutoff
test before mowing; vision obstacle zones (type 26) stay avoided. See
[X series](docs/features/supported-models.md#luba-2-awd-x-series-unlocked).

**Obstacles identified without the Contact test, and from the joystick**. The Learn tab of Service → Obstacle tests
no longer waits for a stationary contact on the connection: the slow approach is available at once (it still stops
after 1 m, 30 s or 3 s without moving, and a contact during it validates detection). **Obstacle in front of the
robot** places an obstacle against the bumper from the robot's pose, without any command, with an adjustable distance,
type, radius and margin. While driving with the joystick, a bumper contact (1014, or the collision lock 25 announcing
it) stops the robot and opens the **Obstacle touched while driving** sheet over any screen: keep it with its size, or
dismiss it; the contact otherwise stays on the map (origin "manual control"). See
[obstacles](docs/features/obstacles.md).

**No more app crash while a route is being drawn**. The live map could kill the app in the middle of a route: on a
redraw, the clipping area (zones minus no-go zones) went through a boolean path operation that Skia sometimes refuses,
and Compose turned the refusal into a fatal exception (border loop on the Fold, 2026-10-22, stopped at edge 180/354). The
operation that fails now leaves its shape out of the clip instead, non-finite points (position, trace, vertex) are kept out
of the framing and of the drawn paths, and a view not measured yet keeps a positive scale.

**Robot stuck in self-check 41: weak satellite signal, not a lock**. Self-check values are now named after the table
of the Mammotion app: 41 is "weak satellite signal" (40, 42 and 99 are the other positioning conditions; 11, 23 and
25 match what was already observed). The robot stuck in 41 was shown as locked, with an **Unlock** that could not work
and the advice to press STOP then Start, while the joystick was refused. A note now explains that the positioning is
lost and that there is nothing to unlock; the **joystick stays allowed** (blades OFF, bumper and lift still stop it)
to drive the robot under open sky; mowing and moves stay refused until the signal is back. During mowing, the pause
waits up to 5 minutes instead of 30 s before giving up, then resumes as usual. The condition name shows in the Robot
tab and in the log. See [positioning lost](docs/features/safety.md#positioning-lost-self-check-41).

**Slow approach, gentle driving and contacts while driving**. The obstacle slow approach drove at 20 units, where the
LUBA 2 does not move: it always ended as "Presumed blockage". It now drives at 80 units (≈ 7.6 cm/s), and a halt of
the robot against the object (collision lock 25, or 3 s without moving) is no longer an interruption: the error history
is read for 3 s, a 1014 or the lock give **Contact detected**, a halt after at least 5 cm without any code gives
**Stopped in front of an object** with the obstacle proposed (bumper not validated). Gentle joystick driving no longer
stops with "Wheels commanded without progress": the expected distance only counts the command above the low-speed dead
band (100 units), a lift at a normal speed is still caught. A contact while driving is now detected: the joystick reads
the robot's error history every 500 ms (the LUBA 2 only gives the 1014 there, and nothing read it while driving), and a
stop on wheels without progress keeps the 3 s window for a late 1014. See [obstacles](docs/features/obstacles.md).

**Bumper contact while driving and during the slow approach, for real**. The LUBA 2 only records a bumper contact
(1014) in manual mowing mode (state 20). The joystick and the obstacle slow approach drove it in ready mode (11), so a
pressed bumper produced nothing at all (Fold log of 2026-10-22: error history unchanged, state 11 throughout). Both
now drive in manual mode with blades OFF, renewed every 500 ms like routes do (the approach waits up to 5 s for it to
be confirmed); releasing the joystick leaves that mode. See [obstacles](docs/features/obstacles.md).

**Finishing of the gaps after a mowing**. When a finished mowing leaves at least 1 m² unmowed according to its real
coverage (and no more than 30 % of its zones, where mowing again is the right answer), the end-of-mowing report and
the task sheet offer a **Finishing**: "Left unmowed: 3.2 m² in 4 gaps", **Prepare the finishing**. The button opens
Service → Trial mowing targeting those gaps (outlined in orange) instead of a painted zone. Each gap is widened over
the mowed grass by the lap inset plus 20 cm, so that the lap of each piece runs on its ragged edge and the passes
cover it, even for a gap about 1 m wide where a painted zone of the same gap only left its centre line; along a zone
boundary, the lap is the usual border lap. Every cutting pass is checked against the LUBA 2 footprint on the robot
map (`TrajectoryEnvelope`), and the route is refused above half the cutting length of a new mowing of the zones; the
page shows its length, its share of a new mowing and the envelope result. Same planner, route checks, protections and
resume as any mowing. Measured on the reference map: a 1 m band left across Aire de jeux is closed entirely, a 3 m
band to 2 %, with a route about a quarter of a new mowing. See [real coverage](docs/features/mowing-history.md#finishing-of-the-gaps).

**Transits away from Danger portions and start direction**. Boundary portions typed **Danger** now count: links
between passes and zones, the access to the first pass, returns to the base, recharges and resumes keep the chassis
at least 0.8 m from them, whatever the detour (round the other side of a bed rather than along a drop or a road). A
pass running along the Danger portion is only left and reached straight away, and where no transit outside that band
exists, the usual safe transit is kept: a preference, never an exclusion. The **Start** marker of the map and of the
route preview now carries an arrow showing the direction the robot sets off in. Measured on the reference map: robot
at a far corner of each zone, the chosen start costs 0.7 m of initial transit over the seven zones against 134 m to
the fixed anchor of the plan. See [border types](docs/features/map.md#border-types) and
[nearest start](docs/path-planning/ENGINE.md#nearest-start).

**Border lap adapted to the border types**. The border lap and the pass ends now follow the type of each boundary
portion: **Open lawn** at 2 cm from the outline (cut as close as possible), **Curb** and untyped at the set margin,
**Wall** at least 12 cm (no rubbing), **Danger** at least 55 cm, so that no pass footprint, pivots included, comes
closer than 40 cm (checked with the chassis envelope; an unmowed strip is left there on purpose). The route preview
lists the strategy of each type present ("Borders by type"). The transits, the robot map and the safety checks are
unchanged. See [border types](docs/features/map.md#border-types).

**Mission control in the mowing bar**. During a mowing, the bar shows the robot's deviation from the edge being driven
("Deviation 4 cm left") and the waypoint aimed at with its distance ("waypoint 12/240 in 3.2 m"), directly or through
the gateway, and a live end: "End ≈ 16:40 · 1 h 05 left · 1 recharge left", recomputed from the cutting speed, battery
use and charge rate measured on this mowing (incidents and bypasses included), the launch forecast filling in for the
first minutes ("(forecast)"). See [mowing bar](docs/features/real-mowing.md#mowing-bar).

**Smart resume after a recharge or a blockage**. After a recharge, the robot no longer goes back to the interrupted
point first when that costs transit: the remainder may start with the block (whole cell, or a segment set aside)
that minimises the total transit from the base back to the base, the interrupted cell being finished later from its
interrupted point (2 m saved at least; not with height passes). Applied to the recharge cycle of a mowing and to the
resume of a mowing whose robot charges on the base. Measured on the reference map (four zones): 17 to 35 m of transit
saved depending on the interruption point, every remaining stripe kept. A robot whose wheels turn without moving
(soft ground, root) no longer stops the mowing: the place is recorded as a blockage and bypassed like a bumper
contact. When a bypass is impossible (object too large, no detour, repeated exits at the same place), the segment is
deferred to the end of the mowing with its position and tried again there, given up if the robot is blocked again
(counted as skipped). The save keeps the reordered remainder; "Resume further on" is not offered on it. See
[resume](docs/features/mowing-resume.md#smart-resume-after-a-recharge-or-a-blockage).

**ESP32 gateway brought up to the app**. The ESP32 gateway firmware catches up with the Android gateway on every
point that does not need autonomous tracking: its refusals, link losses and safety stop reports use the same French
protocol texts again (translated into the pilot's language by the app, "STOP écrit…" recognised as a confirmed stop);
the Bluetooth search lists every Mammotion mower (Luba, Yuka, Ezy-, Kumar, Maston) and reports a refused scan to the
pilot instead of an empty list; the blades OFF of its safety stop keeps the cutting height of every model (20 to
100 mm, H versions included, instead of 25 to 70 mm); the serial console command `pair` prints the pairing link of
the Android gateway's QR code. A search requested while the gateway tries to reach its retained robot now cancels
that attempt instead of answering after the app has given up. Fixed: a pilot request arriving while the gateway
connected to the robot or waited for a write confirmation could end that wait early as a success (gateway stuck
"busy", no more reconnection or search, possible restart, write reported confirmed too early). Autonomous tracking
came next (below). See
[ESP32 gateway](firmware/esp32-gateway/README.md).

**Autonomous tracking on the ESP32 gateway** (firmware 0.3.0). The ESP32 gateway now follows the routes prepared by
the pilot on its own, like the Redmi: it announces `autonomy` and `dock-exit` in WELCOME, receives the route and the
free physical surface once, then follows them with the same loop, guards and thresholds as the Android gateway
(C++ port of `LegRunner` and its building blocks: path follower, dead reckoning with the 0.6 s command delay, blade
gates, height, 30 cm deviation and 1 m drift on the return, chassis envelope on the WKB surface, obstacles, collision
lock, station exit, robot telemetry decoded on board, bumper contact and lift, gateway fallen off the robot). A
Wi-Fi outage no longer stops the robot: the tracking carries on, progress and survey samples are handed back when the
pilot returns, the robot stops after 20 min without a pilot, and the gateway asks for the official Mammotion docking
when a return ends with no pilot. A pilot write, a deliberate departure or the new **Stop the autonomous tracking**
button of the gateway page stops it (blades OFF, zero speed). No update over Wi-Fi and no release of the robot while
a tracking runs. ESP32 limits: routes and surfaces of 1.5 MB at most (refused with the reason beyond), no phone tilt
(no Slope/Terrain layer), no overheating stop (no sensor). 43 tests on a simulated robot, not tried on the robot. See
[autonomous gateway](docs/AUTONOMOUS_GATEWAY.md#esp32-gateway-2026-10-23).

**Sync with the Mammotion app: join onto the outline faced in place first**. The straight join from the approach
point to the outline ends half a chassis + 15 cm from the element. Under 25° of misalignment the tracking turns while
moving: that arc took the chassis towards the element and the envelope check refused the join three times
("Join onto the outline interrupted"), on 8 draws of the position noise out of 40 on the simulated robot (also the
occasional failure of the map sync bench test). The robot now faces the join point in place before driving it, after
a recovery too: no join refused in 80 draws. The outline is now also started facing its first edge in place (the join
left the robot up to 25° off, and the arc that corrected it took the chassis towards the element): over 300 draws,
outlines abandoned fall from 17.7 % to 11.7 %, none at the join any more. The remaining ones are safe aborts of the
footprint and corridor checks (nothing recorded, corrections kept: start the sync again), whose margins are kept until
the first real tries. See [map sync](docs/features/map-sync.md#what-is-verified-what-is-not).

**What was tried on the robot**. Most of this version was checked on the simulated robot and the reference map, not
on a LUBA: smart resume, finishing of the gaps, transits away from Danger portions and border lap by type, mission
control, sync with the Mammotion app, and autonomous tracking on the ESP32 gateway (board tried, never on the robot).
The bumper contact in manual mode, the slow approach at 80 units and self-check 41 come from what the robot did
(2026-10-22), but their fixes have not been tried on it yet. The Luba 2 AWD X series has its connection, map, camera
and STOP checked, and was never driven by DumbyLuba: run the command cutoff test before mowing. Keep STOP within reach
for the first mowing with this version.

Version 1.15.1 (184): **map reading that no longer stalls on a drawing**. A tester's export (app 1.15.0, cloud reading, 48
elements announced) stopped at 3 elements every time: the 4th element was a drawing (SVG pattern of the Mammotion app,
`toapp_svg_msg`), never acknowledged, so the robot repeated it five times and went silent until the 90 s timeout. The
reading (Bluetooth and account) now works element by element like the Mammotion app: every reading frame is echoed,
stray ones included; drawings are acknowledged and counted as read without boundary; an element that stops answering
is asked again (5 s / 3 s over Bluetooth, 10 s / 8 s over the account) then left out, and the reading goes on instead
of waiting for the global timeout, which becomes an overall bound (5 min Bluetooth, 4 min account). An element left
out or answered empty keeps the map incomplete, with the count in the message: a no-go zone never vanishes silently.
Element types the application does not interpret (LUBA 3: 21 to 24) no longer keep the map open: they are kept,
drawn and cached, and the mowing computation and the moves refuse the map while it holds them (their types are named).
Each element is now in the log (`map_element`, `map_element_retry`, `map_element_abandoned`, `map_frame_ignored`), and
drawing frames by their identifiers only. Not tried on a robot yet.

**Every map element type known to PyMammotion.** Types 3 (dock transfer zone), 10 (planned lines), 12 (dump spot),
13 (drawing), 18 (mowing progress) and 19/20 (corridor) are drawn only; 21 (virtual wall) is a thick red line that
refuses the mowing computation and the moves; 22 (no-go variant, meaning unconfirmed) is avoided by the moves and
refuses the computation; 23 (rectangular no-go zone of the Mammotion app, LUBA 3) is a hole for the computation and
the moves, like a no-go zone. An unknown type never blocks the reading any more: the element is kept even without
points, drawn, cached (any type is read back), and refuses the computation (and the moves when it is not a closed
outline); the refusal names each element and its type. A frame the reading does not understand is skipped and noted
(`map_frame_error`), a refused element-list frame is asked again; only the size limits end the reading. See
[map element types](docs/features/supported-models.md#map-element-types). Types 21 to 23 are interpreted from
PyMammotion, not from a map read by DumbyLuba.

Version 1.15.2 (185): **model trial on a LUBA 3 AWD whose bumper reads "alert" at rest**. A LUBA 3 owner could start none of
the three tests: the bumper slot of `sensor_status` read 1 ("alert") all the time, bumper free
([DumbyLuba#2](https://github.com/cleborgne-pro/DumbyLuba/issues/2), no log). Arming the trial while it reads 1 now
keeps this value as the robot's resting value: the command cutoff test, the low-speed joystick and the blade test
ignore it, and an error/obstacle bumper value (2–7) or the collision protection still refuses or stops them.
The arming dialog and the armed trial say so; the LUBA 2 is unchanged. Not tried on a LUBA 3 yet. See
[Model trial](docs/features/supported-models.md#model-trial).

Version 1.16.0 (186): **LUBA of the account recognized by its product key**. A LUBA AWD 5000 (LUBA 1, firmware
1.10.5.246) working in the Mammotion app gave "0 LUBA in the account" once signed in
([DumbyLuba#3](https://github.com/cleborgne-pro/DumbyLuba/issues/3), app 1.15.2): the account list kept only the
devices whose name starts with a mower prefix (`Luba`, `Yuka`, `Ezy-`, `Kumar`, `Maston`), and the account name of this
robot carries none. A device is now kept when its name **or** its product key is a mower of the Mammotion table already
used for the model detection (13 LUBA 1 keys, `ModelSupport.isMower(name, productKey)`, `RobotModel.fromProductKey`);
that table holds no RTK station, pool cleaner or charging pile key. Each device left out is logged as
`cloud_device_skipped` with its product key, the start of its name (the model part up to the first `-` or `_` and 2
characters, otherwise 3 characters, never more than half of the name) and its length, never the full name, serial
number or iotId, so the anonymized ZIP export keeps it. An account with devices none of which is recognized now says
"N devices in the account, none recognized as a Mammotion mower: export the diagnostics (Service → Logs → Export all)
and report the model"; an empty account says "No device in the account".
Read-only mode is unchanged: motion stays bound to the validated name prefixes (`Luba-VS`, `Luba-VP`), so a robot listed
by its product key moves no more than before. The Bluetooth scan, which found no robot either (the Mammotion app
probably holds the link), is not changed. See [supported models](docs/features/supported-models.md#models). Not tried
on that robot yet.

**Sync with the Mammotion app: outline no longer driven askew.** On the bench, 35 outline recordings out
of 300 draws of the position noise were abandoned (11.7 %) and the actual chassis of the simulated robot entered the
no-go zone being recorded on 7 draws out of 60: each drive confirmed its heading again over its first 15 cm of straight
line, that is over the short link before the outline, where 1 cm of RTK noise put it up to 10° off, and the robot then
drove the outline that much askew. Two changes of the Fold tracking (`DeadReckoning`): after the first confirmation,
the heading gap is measured again over the whole straight line as long as the robot keeps driving straight (up to 1 m,
≈ 1.4° of noise over 60 cm instead of ≈ 5° over 15 cm); the drives chained by the sync (move, join, outline) keep the
gap of the previous drive when it was measured over at least 40 cm of line and the robot has not moved since
(`NavHeadingMemory`: 30 cm, 5°, 1 min; logged as `nav_heading_kept`). Bench: 1 outline abandoned out of 300 draws
(0.3 %), no contact over 60 draws; `MapSyncBenchTest` now checks the actual chassis never touches the zone. The
measurement over the whole line applies to every drive tracked by the phone (moves, routes, mowing) and by the Redmi
gateway (same code); the ESP32 gateway is unchanged. See [map sync](docs/features/map-sync.md). Not tried on a robot yet.

**Turn Optimizer: lawn friendly U-turns.** Each U-turn between two passes now compares the pivots in place, a rolling
U-turn (Dubins arcs of 0.35 m, 4° per vertex, followed without stopping), a rounded loop and a multi-point turn (never
possible: the tracking does not reverse), each checked on the safe surface and the chassis envelope, and keeps the one
that costs least in duration, lawn wear (degrees pivoted in place) and risk (chassis within 5 cm of the boundary). New
task setting *Advanced settings* · **Lawn friendly** (off by default, routes unchanged): passes taken one in two or
three in each cell so that the rolling U-turn fits, kept only where it costs no more runs and U-turns than the zigzag,
wear weighed in the orientation. Reference map (25 cm): degrees pivoted in place on the passes −53 %, same surface
within 0.1 %; tracking bench: Potager 33 to 36 % less time pivoting in place, whole mission 2 to 5 % longer, Aire de
jeux 5 to 8 % less, same duration within 1 %, deviation ≤ 21 cm. See [U-turns](docs/features/mowing-preparation.md#u-turns-turn-optimizer).
Not tried on a robot yet.

**ESP32 gateway paired with its PWR button (firmware 0.3.1).** Until now the ESP32's code was only shown on the
serial console: with the Fold still holding the Redmi's code, the ESP32 refused it and there was no way to find the
code without a USB cable. A short press on the board's PWR button (it restarts the ESP32) now opens a 3 min pairing
window, shown by an LED double flash: Service → Wi-Fi gateway → **Pair the ESP32 (PWR button)** finds it on the Wi-Fi,
reads its pairing link (`GET /pair`, the same link as the QR code), checks the code with a real session and saves
it. The status page also shows the code and the link during the window. The window opens only after a press or a
power-up (not after a software restart, an update or a crash), closes as soon as a pilot authenticates, and `/pair`
answers 403 outside it. Installing 0.3.1 still needs the USB cable once (an update over Wi-Fi asks for the code). Tried
on the board (2026-10-25, over USB then Wi-Fi): window opened after a power-on reset (USB reset, same EN pin as PWR),
`/pair` 200 with the link and `/status` without the code, code taken from `/pair` accepted by `tools/gateway_client.py`,
window closed right after (`/pair` 403), not opened after a software restart (`reboot`). Opening the serial console
also resets the board and opens the window. App button not tried on the Fold yet.

**ESP32 gateway: route tracking no longer refused for memory, steadier setpoints (firmware 0.4.0).** On 2026-10-25 the ESP32 refused
a 231-edge mowing route twice in a row ("Mémoire insuffisante pour lancer le suivi") after a 1498-edge route: each
tracking created its own task, whose 20 KB stack needs one contiguous block of internal RAM, fragmented by the uploads
and the decoded surfaces. The tracking and the route decoding now run on two workers created at boot, fed through a
queue; envelope surface indexes are kept in PSRAM, and the gateway keeps the last 4 routes and surfaces of each kind
like the Android gateway (it kept 2, while the pilot assumes 4 and does not send them again: "Surface d'enveloppe …
non reçue"). Jerky tracking on the ESP32: the robot notifications were handled by the task that also waits for each
GATT write confirmation, so the telemetry reached the tracking late and stamped late, and the dead reckoning predicted
from a wrong fix time; they now have their own task, as on Android. Queued writes now go out back to back (an idle
wait of up to 20 ms separated them), and the Bluetooth link asks for a 15-30 ms connection interval (default 30-50 ms;
Wi-Fi coexistence makes the ESP32 skip connection events) with reconnection scanning at half duty. Wi-Fi joins the
strongest access point of the network at full transmit power; `/status` adds the largest internal RAM block, the free
stack of each task, the Wi-Fi channel and the last disconnect reason. Native tests added for the workers and the kept
surfaces. Not tried on the board or the robot yet.

**ESP32 gateway: less airtime on Wi-Fi, outages measured (firmware 0.4.0).** The pilot session sent each frame (HEALTH, every robot
response, PING) in its own write; with Nagle off each became a TCP segment and a radio frame, airtime shared with
Bluetooth. Each pass now gathers them into a single write (`gw::proto::gather`, native test), same frames, same order
and same PING rule. The station uses a 20 MHz channel (HT20), sturdier with the weak signal under the shell and
alongside Bluetooth; modem sleep stays at its minimum level. `/status` adds `last_outage_ms` and `max_outage_ms` to its
`wifi` block (from the loss to the new IP address) to tell whether a reconnection exceeds the pilot's 2 s silence
limit. Console output gets a 1 KB transmit buffer so that the robot, notify and pilot tasks no longer wait on the UART.
Not tried on the board yet.

**Border passes joined along their axis, not nose first.** Border mowing of 2026-10-25 (Aire de jeux, swing poles):
after a stop, the link back to a border pass arrived square to it (74° on the replayed case), so the front of the
robot, 35 cm ahead of its centre, went over the border and the tracking stopped again ("Enveloppe robot hors du
couloir sûr"), on each resume further on. A link meeting a pass that lies closer to the outline than the comfort
distance now ends along the pass axis (last segment within 25°, from an approach point inside the zone, at most 3 m
longer), for the drift resume, the link after a contact bypass, the mission start or resume and the other links built
from the robot's pose; the resume searches prefer the nearest entry where this fits to a closer entry met nose first.
`AlignedBorderArrivalTest` replays the field pose on the reference map. See
[real mowing](docs/features/real-mowing.md). Not tried on a robot yet.

**Gateway fall detector: no stop on a stale drop point.** On 2026-10-25 at 15:54:58 the Redmi gateway stopped the
robot with "Passerelle tombée du robot" at a point 1.5 m back left a minute earlier: its signal read −19 dBm until the
end of a tracking and −51 dBm from the start of the next one, and the same phone then drove the robot 12 m with a
steady −24 dBm. The drop point is now only trusted when the first weak reading comes at most 3 s after the last normal
one, or with the robot still within 75 cm of it; otherwise the usual level is learned again. After a real verdict, the
next tracking still concludes from the known drop point. Same rule on the ESP32 gateway (gwcore, firmware 0.4.0). See
[gateway](docs/features/gateway.md). Not tried on a robot yet.

**Short positioning losses ridden through during a route.** Under the raised play house of the Aire de jeux
(2026-10-25), the robot raised self-check 41 "weak satellite signal" (RTK float) for one second at 15:38:21 and
15:51:26, then for two minutes at 15:38:40; the route stopped at once each time, while the robot kept publishing
moving positions and accepted the commands (driven out with the joystick, protection still raised). A positioning
condition (40, 41, 42, 99) with the robot still in manual control is now ridden through for up to 20 s and 5 m from
where it appeared, every other check unchanged; beyond, the usual stop and 5 min pause. Same rule on the Fold, the
Android gateway and the ESP32 gateway (`PositioningGrace`, gwcore, firmware 0.4.0). See [safety](docs/features/safety.md#positioning-lost-self-check-41).
Not tried on a robot yet.

**Deleted obstacles no longer come back.** Contacts the robot dates more than 15 s before they are read are no longer
placed at the robot's current position: on 2026-10-25 the contacts of the obstacle learning trials on the swing poles,
read 20 to 63 s later while driving by hand, were logged about 1 m away and every mowing computation then avoided them
as presumed obstacles. The resume of an interrupted task also leaves out the presumed obstacles of its start that were
deleted since (contacts dismissed). See [obstacles](docs/features/obstacles.md) and [resume](docs/features/mowing-resume.md).

**Self-check 25 against a no-go zone: no phantom obstacle, joystick allowed.** Border mowing of 2026-10-25 at
15:33:37 (Aire de jeux): pivoting at a corner of the border pass, the robot stopped with its centre 18 cm from a no-go
zone and the rear of its chassis inside it, and raised self-check 25 ("outside the task area") without any contact
code. Taken for a collision lock, it left an estimated obstacle in front of the robot, a back-off was refused (the
no-go is right behind), the joystick was refused and ten **Unlock** attempts failed until the robot was pushed by hand.
With the robot centre inside a no-go zone or within 35 cm of it, bumper and lift clear, a route now stops on 25
without a contact code, without recording an obstacle or backing off, and keeps its progress for the resume; the
joystick ignores 25 there as beyond the map, and the map shows "Against a no-go zone (self-check 25): drive the robot
out with the joystick" instead of the **Robot stuck** panel. The move to a point keeps its stop there. Elsewhere 25 is
handled as before. `OffMapLatchTest` replays the pose on the reference map. See
[safety](docs/features/safety.md#self-check-25-beyond-the-mapped-zones-version-1110). Not tried on a robot yet.

**Route start through a gateway: report subscription no longer stops the task.** On 2026-10-25 at 15:31:31 a border
task through the Redmi stopped 2 s after its start ("timeout GATT (ROUTE_REPORTS sans confirmation en 1,5 s)") and the
link closed; the same task restarted 8 s later without trouble. The report subscription of a route start is now
handled like the other link keepalives through the gateway (5 s, awaited across a Wi-Fi cut, then dropped); setpoints,
STOP and blades keep the strict 1.5 s.

**A gateway left on no longer takes the robot back from the one in use.** On 2026-10-25 at 15:23 the robot was
restarted under the ESP32 gateway in use: the ESP32 then saw no advertisement for five minutes and the Fold found no
LUBA over direct Bluetooth either, because the Redmi gateway, idle but still retaining the same robot and retrying
every 10 s, had reconnected first (a LUBA accepts a single Bluetooth connection and stops advertising while held). Both
gateways (Android and ESP32, `gw::ReconnectPolicy`) now retry on their own only while in use (pilot connected,
autonomous tracking) and for 10 min after; beyond, a link that is up is kept, but once lost the robot is left to the
device using it and reconnected as soon as a pilot asks for it. The gateway page shows "not connected: gateway unused
for 10 min", the ESP32 `/status` gives `retry_paused`. See [gateway](docs/features/gateway.md). Not tried on a robot
yet; the ESP32 needs firmware 0.4.0 and the Redmi the new app.

**ESP32 gateway: Wi-Fi without power save next to Bluetooth (firmware 0.4.0).** The gateway firmware moves to version
0.4.0 (`gateway-0.4.0` in `/status` and on the console, after 0.3.1), which gathers the ESP32 changes of this entry,
and from arduino-esp32 2.0.17
(ESP-IDF 4.4.7) and NimBLE-Arduino 1.4.3 to arduino-esp32 3.3.12 (ESP-IDF 5.5.5, pioarduino platform 55.03.312-1,
PlatformIO Core 6.2.0 or later) and NimBLE-Arduino 2.5.2. IDF 4.4 refused Wi-Fi without modem sleep while Bluetooth
runs, so the station only woke at the router's DTIM beacons, the main cause of receive latency from the pilot; IDF 5
accepts it. The station now runs with `WIFI_PS_NONE` by default; the console command `wifi-ps none|min` (stored)
switches back to modem sleep to compare both on the board, a refused `none` is logged and falls back to `min`, and
`/status` gives the mode in force (`wifi.ps`). The radio is still shared with Bluetooth, the gain is to be measured.
Protocol, safety stop, PWR pairing, Bluetooth parameters, OTA with rollback and saved settings are unchanged. A board
in 0.3.1 takes the image over Wi-Fi with its old IDF 4.4.7 bootloader: tried on the test board on 2026-10-27, with
0.3.1 rebuilt from 596660fd and written over USB with its own bootloader, partition table and `boot_app0` (flash not
erased, NVS kept). A reset before the 60 s confirmation brought 0.3.1 back ("the new version did not start (app1)");
the next update (1,642,352 bytes sent and written in 15.2 s) restarted on `app1` in `pending_verify` and was
confirmed after 60 s; `/status` then gave `gateway-0.4.0`, `wifi.ps: none`, `heap_internal_free` 74,392 and
`heap_internal_min` 72,096 bytes, with the Wi-Fi network, the code and the retained robot kept. The bootloader read
back afterwards is still the IDF 4.4.7 one, as on the boards in service (OTA never writes it). Image 95.4 % of the
OTA slot (78.1 % before), 83.5 % with the ESP-IDF configuration below. See
[ESP32 hardware](docs/features/esp32-hardware.md) and the
[firmware README](firmware/esp32-gateway/README.md#toolchain-arduino-esp32-3x-esp-idf-55). Latency gain not measured
with the robot yet.

**ESP32 gateway: internal RAM freed with an ESP-IDF configuration of its own (firmware 0.4.0).** With the precompiled libraries of
arduino-esp32 3.3.12, a trial of three 990 KB routes and three 2,000-vertex surfaces uploaded back to back left as
little as 548 bytes of internal RAM (the RAM of the task stacks, Wi-Fi and Bluetooth). `platformio.ini` now has
pioarduino rebuild the Arduino IDF libraries (`custom_sdkconfig`, about 3 min on the first build): Wi-Fi and lwIP
buffers in PSRAM (`CONFIG_SPIRAM_TRY_ALLOCATE_WIFI_LWIP`, 6 static TX buffers), `malloc` blocks over 256 bytes in
PSRAM (`CONFIG_SPIRAM_MALLOC_ALWAYSINTERNAL`, 4,096 in the core), `esp_timer` and timer service stacks back to 4 KB
and 2 KB, Bluetooth controller in BLE-only mode for one link without the Bluedroid host, NimBLE host memory in PSRAM;
Zigbee, RainMaker, Insights, provisioning and other unused components are left out, and `tools/drop_unused_libs.py`
keeps the Matter and modem libraries off the link line (13.4 KB of static RAM). Flash and PSRAM keep the 80 MHz of
the precompiled libraries (`custom_sdkconfig` sets it back: the rebuild would derive 40 MHz from the board). Same
trial on 2026-10-26: lowest internal RAM 61,256 bytes (74 KB free at rest instead of about 22 KB, largest block never
under 61 KB), static RAM 63,339 bytes (78,000), IRAM left 13,121 bytes (2,653), image 83.5 % of the OTA slot
(95.4 %), all blobs accepted, no Wi-Fi outage, no restart. `/status` adds `heap_internal_free` and `heap_internal_min`, the console state line the
same two values. Task stacks in PSRAM were rejected: the board's ESP32 is a revision 1.0, whose PSRAM cache bug
rules out ROM, Wi-Fi and Bluetooth code and flash writes on such a stack. Bootloader (byte for byte), image header
(DIO, 40 MHz, 4 MB), flash and PSRAM speeds, partition table, rollback, Wi-Fi power save, protocol, safety stop and
PWR pairing are unchanged; 199 native tests pass. **The robot
was not connected during the trial** (the LUBA was not advertising: gateway attempts timed out, scans from the gateway
and a Mac found nothing, the Redmi held no link), so its share of the memory is still to be measured; the update
from 0.3.1 through an IDF 4.4.7 bootloader was tried on 2026-10-27 (above). See the
[firmware README](firmware/esp32-gateway/README.md#esp-idf-configuration-of-the-gateway-internal-ram) and
[ESP32 hardware](docs/features/esp32-hardware.md).

**Robot trial plan for the three NOW roadmap items.** [docs/ROBOT_TRIAL_PLAN.md](docs/ROBOT_TRIAL_PLAN.md) gathers
in one field session the autonomous tracking by the Redmi gateway, the motor watchdog with the recharge/resume cycle
and the map sync with the Mammotion app: order of the day (blocks B0 to B9, about 8 h), preparation, safety rules,
steps with the app labels, measurements, proposed thresholds to agree on, gaps that the app cannot measure yet, and a
report template (`docs/ROBOT_TRIAL_<date>.md`). It notes that with the gateway the return-reserve threshold is fixed
when each tracking job is handed over, so the reserve is judged on a tracking started far from the base. The
documentation no longer says the ESP32 gateway lacks autonomous tracking (announced since firmware 0.3.0; gateway page
section renamed "Autonomous tracking (Android and ESP32 gateways)"), and the docs index and milestone M8 of
FEATURES.md no longer describe the autonomous gateway as never tried on the robot (used from Oct 14 to 16, full
checklist still to run). No code change.

**Mammotion patterns drawn on the map.** The drawings placed in a zone with the Mammotion app (SVG patterns, map
element type 13) were acknowledged and their content dropped: the map reading now keeps each `svg_message_t` by
`dataHash` and `currentFrame` (repeats kept once, a series with another frame count replacing the previous one, a
single frame when `totalFrame` is 0), joins `svg_file_data` in frame order and places the tile from the last frame:
centered on `x_move`/`y_move`, base size × scale (0 meaning 1), turned counterclockwise by `rotate` radians, SVG
stretched over the tile with its Y axis flipped. A tile pushed by the robot into a zone of the list (its parent
`paternalHashA`) is kept too. A minimal SVG reader written for it (`SvgOutline`, no new library, never throws) reads
paths (M L H V C S Q T A Z, absolute and relative), rectangles, circles, ellipses, polygons, polylines, lines, groups,
transforms, `fill="none"` and `fill-rule`, flattening curves to 2 cm on the map; a text that is not SVG (built-in
pattern name) or over 256 KB or 20,000 points keeps the tile footprint only. Active patterns are drawn as a light
purple fill with a thin outline and a dotted tile, switched-off ones (`hide_svg`) as a faded dotted tile only, over
the zones and under the no-go zones and routes; new **Patterns** switch in Map sheet · *On the map* (on by default,
older saved settings keep it on), "· N patterns" at the end of the map source, at most 64 patterns and 2 MB of SVG
per map, `map_drawing` log entry with length, file name, placement, hidden flag and parent zone (never the SVG). The
patterns are cached with the map (an older cache without them is read as before, an unusable pattern is left out
alone). Reading progress, acknowledgements and retries are unchanged; the mowing computation and the moves ignore the
patterns as before. Placement and assembly come from two community implementations and the only published example.
First real check on 2026-10-27: a text added to the map in the Mammotion app (two frames numbered 1 and 2, rotated
about −0.39 rad, scale 1) was imported and drawn correctly in its zone, which confirms the centering, the base size,
the counterclockwise rotation, the Y flip and the frame numbering; a scale other than 1, a single frame at 0, a
switched-off pattern, a viewBox with other proportions and pushed tiles are still to be confirmed on a capture. See [map](docs/features/map.md#loading-a-map)
and [protocol](docs/MAMMOTION_PROTOCOL.md#map-and-account--research-for-milestone-5).
The map page now shows a capture of that real map with the pattern drawn in its zone (`docs/images/map-patterns.png`).

**Direction of the passes: manual angle.** Task settings get a *Direction of the passes* group under *Route mode*:
**Automatic** (default, the cheapest direction of each zone, plan unchanged: same `planHash` on the seven zones of the
reference map in Zigzag, Checkerboard and Optimized) or **Manual**, one angle for the whole task from 0 to 175° in 5°
steps, counter-clockwise from the map's x axis (both families angle and angle + 90° in Checkerboard). The manual angle
is the only candidate of every zone and is never replaced: a zone that cannot be mowed at this angle leaves the route
not validated, with "Use Automatic." in the check. The preview gives the direction of each zone ("Piscine 59° ·
Figuier 99°"). Optimized ignores the setting (disabled group, with a note); the choice is kept with the other task
settings. Reference map at 25 cm: mission duration −6.8 to +9.3 % against Automatic in Zigzag, −1.2 to +5.5 % in
Checkerboard, every plan valid, computation about half of Automatic (×0.46 to ×0.53). `Preview` carries the row phase and the
pattern applied per zone (`zonePhases`, `zoneModes`), saved in the mission checkpoint (older saves still read). See
[direction of the passes](docs/features/mowing-preparation.md#direction-of-the-passes) and the
[design note](docs/path-planning/PATTERNS.md).

**Direction of the passes: change every session.** A third choice, **Each session**, moves each zone at least 45° away
from the direction of its last real mowing (both families in Checkerboard) when that costs at most 5 % more in the
ranking of the directions, otherwise keeps the automatic direction and shifts the rows by 0.3 spacing (centred, then to
one side, then to the other), so that the same direction and rows never come twice in a row. The direction, row phase
and outline of each zone mowed at 50 % or more (interrupted and resumed mowings included) are kept on the phone
(`zone-orientations.json`, each write merged with the file, so a mowing that ends before the app has read it keeps
the other zones); survey routes, computed on merged outlines, give no zone to their paths; each cutting path counts for the zone it was planned for (`Preview.pathZoneIds`, saved in
the mission checkpoint, older saves read with the zones found from the geometry), so a border loop along an overlapping
neighbour counts for its own zone; a retraced zone and a first mowing find nothing to use, Optimized neither uses nor
changes it, and simulations read it for their preview but do not update it. The
preview shows "(shifted by 8 cm)" after the angle of a zone whose rows are shifted. Reference map, four sessions after
an automatic one on each zone in Zigzag and Checkerboard: 40 of 56 sessions change direction by 45 to 78°, 16 shift
the rows, mission duration −7.0 to +6.2 % against Automatic, coverage within 0.17 point, computation time ×0.96 to
×1.10 of Automatic. See
[direction of the passes](docs/features/mowing-preparation.md#direction-of-the-passes).

**Zamboni mode (experimental).** A fourth route mode, **Zamboni**, keeps the passes of Zigzag (same direction, rows
and surface) and changes their order inside each regular cell: two passes in a row are at least three rows apart at
25 cm (room for a rolling U-turn of 0.35 m) and a pass is taken only once every pass more than 8 rows behind it is
mowed, so the mowed part advances as one block and a stop leaves no isolated stripe in the cell. The order is found
exactly per cell by a sliding-window dynamic programme (`map/ZamboniOrder.kt`, at most 4,096 states per layer,
cancellable) on the duration-plus-wear objective of *Lawn friendly*, with every U-turn checked like the zigzag ones
(safe surface, chassis envelope); a U-turn that does not fit becomes a link, cells under 8 passes (at 25 cm), spacings
under 7 cm and cells where the order would cost more keep the zigzag, and the runs of a cell are mowed in their order.
The direction of the passes applies; *Lawn friendly* is shown on and disabled ("Always on in Zamboni: the order
weighs duration and lawn wear."); the tile note and the preview say "experimental" until the 0.35 m radius is
validated on the robot. Reference map at 25 cm: pivots in place ×0.81 of Zigzag, wear ×0.94, pass duration ×1.037,
mission −10.4 to +2.9 %, coverage within 0.11 point, computation ×1.24, front at most 8 rows; only 38 % of the U-turns
of the regular cells roll, because most pass ends of this map lie along slanted borders where a rolling U-turn would
leave unmowed ends (square to the border, a rectangle: pivots 7020° → 0°, wear ×0.41); these values replace the first
targets of the design note. Tracking bench: largest deviation 0.20 m, no pivot in a pass. Zigzag (fast and Lawn
friendly), Checkerboard and Optimized plans are unchanged (same `planHash`). See
[Zamboni](docs/features/mowing-preparation.md#zamboni-experimental) and
[Zamboni order](docs/path-planning/ENGINE.md#zamboni-order). Not tried on a robot yet.

**Spiral mode (experimental).** A fifth route mode, **Spiral**, mows each zone with passes parallel to its boundary,
joined into inward spirals without U-turns (`map/SpiralSweep.kt`): rings offset by the spacing from the area where the
zigzag passes stop, convex corners rounded to the 0.35 m follow radius, a gentle slant from one ring to the next placed
on a long straight stretch, slits to go round no-go zones and obstacles, one spiral per part where the rings split, and
the centre, thin parts and gaps merged into a few pockets mowed in zigzag. Every ring is checked on the safe surface and
the chassis envelope; a spiral can be entered at either end. The spiral is computed together with the zigzag of the
zone and kept unless it mows more than 0.2 point less; otherwise the zone is mowed in that zigzag and the preview says
"Spiral not possible on Figuier: zigzag used". The direction of the passes and *Lawn friendly* are disabled in Spiral;
the tile note and the preview say "experimental". The five mode tiles now sit on two rows of three equal tiles so that
their labels stay whole on a folded Fold. Reference map at 25 cm: spiral kept on 6 of 7 zones (Figuier in zigzag),
coverage within 0.10 point, cutting length ×1.006 to ×1.142, mission +5.5 to +21.6 % and pass duration ×1.26 to ×2.5
(the rings follow every bend of the recorded boundaries; the pockets are short zigzags), computation ×1.24 (target
×1.0: the zigzag is computed anyway for the comparison and the fallback); rectangle 16 × 11 m: same surface, length
×1.003, 2 U-turns instead of 39. Tracking bench: largest deviation 0.20 m, no pivot in a stripe. Zamboni: a zone none of
whose cells could be reordered now gets "Zamboni on <zone>: no regular cell, zigzag order" in the preview
(`Preview.zoneReorderedCells`, saved in checkpoints). Zigzag (fast and Lawn friendly), Checkerboard, Optimized and
Zamboni plans are unchanged (same `planHash`). See [Spiral](docs/features/mowing-preparation.md#spiral-experimental)
and [Spiral](docs/path-planning/ENGINE.md#spiral). Not tried on a robot yet.

**Zamboni: a dead end in the order no longer refuses the route.** The runs of a Zamboni cell are chained (entered at
one end, then driven in their order); on Aire de jeux at a manual 0°, 115° or 155°, this order left no safe link to the
rest of the zone and the route was refused ("No safe link to the remaining blocks") although Zigzag mows these angles.
Such a plan is now computed once more with that zone ordered as in Zigzag (same runs, no chain) and kept if it is
validated; the preview says "Zamboni on <zone>: no safe link in the Zamboni order, zigzag order"
(`Preview.zoneReorderedCells` −1). Plans validated today, in every mode, are unchanged (same `planHash`). See
[Zamboni order](docs/path-planning/ENGINE.md#zamboni-order).

**Route preview after a settings change.** Changing a task setting (mode, spacing, direction, height, borders…) and
then tapping *Route preview* failed with "Map changed: recomputation required": the button kept the computation of an
older screen state, because two references to one local function compare equal whatever values they capture, and
Compose reused the first one. The map screen callbacks (route preview, simulation, start, station actions, resume) and
those of the Service test pages now always run on the latest state, through one stable callback
(`ui/components/LatestAction.kt`). A map or obstacle change during the computation still refuses the route. Route
plans are unchanged (no planner change). See [map screen callbacks](docs/ROBOT_ROUTE_BLE.md#map-screen-callbacks-latest-composition-oct-27).

**Manual direction chosen on the map.** In *Direction of the passes* → **Manual** (Zigzag, Checkerboard, Zamboni), a map
of the chosen zones now sits under the *Angle of the passes* slider: zone outlines and no-go zones crossed by light
guide lines at the chosen angle (both families in Checkerboard), with the angle in its corner, redrawn on every 5° step.
Drawing a finger across the map along the wanted direction sets the angle; two fingers move, zoom and turn the view.
Nothing is computed while the angle is chosen: the guide lines are straight lines clipped to the zones minus their
no-go zones (`map/OrientationGuide.kt`), with a readable spacing rather than the real one, drawn in the map frame of the
route preview; *Route preview* then computes the route at that angle, as before. Automatic and Each session are
unchanged, and so are the plans of every mode (no planner change). See
[direction of the passes](docs/features/mowing-preparation.md#direction-of-the-passes).

**Spiral from the edge or from the centre.** In *Route mode* → **Spiral**, a *Spiral direction* setting now sits under
the tiles: **From the edge** (default) or **From the centre**, kept with the other task settings (`spiral_direction`;
an unknown value reads back as From the edge) and while another mode is chosen. The route preview shows "Spiral from the
edge (experimental)" or "Spiral from the centre (experimental)", and the Spiral note follows the choice. From the edge
is the spiral as before (same `planHash` on the seven zones of the reference map in Spiral, Zigzag, Zamboni and
Checkerboard). From the centre keeps the same rings and pockets and drives every chain backwards, from its innermost ring
out to its outer ring, the chain built nearest to the base last (it ends at the boundary near the base). Each reversed
chain is checked again (safe surface, chassis envelope with the pivots at its vertices: the check is not symmetric for a
chassis whose front and rear overhangs differ); one refused backwards keeps its inward direction. The zigzag of the
centre a chain starts from is mowed first, then the chain is entered at its centre end only, and where the rings split
the chains of the inner parts come before the one around them (`SpiralSweep.Result.parents`, `Preview.outwardRuns`,
applied by `LocalMowingOrder`); other modes and the edge direction order as before. When this order finds no safe link
to the remaining blocks on a zone, the zone is planned from the edge and the preview says "Spiral from the centre not
possible on <zone>: spiral from the edge used" (`Preview.zoneReorderedCells` −1). A resume drives the saved route, so it
keeps its direction; the order of the cores and inner chains, and of every path mowed before a chain near its centre
end, is saved with it (`Preview.outwardPaths`, mission checkpoint), and the smart resume after a recharge refuses an order that would drive a chain before a part of its core
or of the chains inside it still to mow (`SmartResume.outwardRules`; on Enfer it moved the core passes to the end to save
about 7 m of transit). Reference map, 25 cm: from the centre on 5 of the 6 spiral zones (Aire de jeux from the edge),
coverage unchanged, mission −0.0 to +4.8 %, transit up to +52 m (Piscine); 12 × 8 m rectangle: same chain and coverage,
core first, mission +0.2 %. See [spiral direction](docs/features/mowing-preparation.md#spiral-direction) and
[Spiral](docs/path-planning/ENGINE.md#spiral). Not tried on a robot yet.

**ESP32 gateway on the Olimex ESP32-S3-DevKit-Lipo (firmware 0.5.0).** The gateway firmware moves to version 0.5.0
(`gateway-0.5.0`) and builds for a second board, the Olimex ESP32-S3-DevKit-Lipo (EA variant: ESP32-S3-WROOM-1(U)-N8R8,
8 MB flash, 8 MB octal PSRAM, u.FL antenna), now the default environment: `pio run -e s3lipo -t upload` through its
USB-UART port, `pio run -e ota-s3lipo -t upload` over Wi-Fi. The T-Call V1.3 boards in service keep `tcall` and `ota`.
What depends on the board sits in `src/board.h`: on the T-Call, 2G modem off, LED on GPIO 13 and IP5306 power manager
as before (same ESP-IDF configuration, partition table and bootloader byte for byte, same static RAM; the code only
moved); on the Olimex board, LED on GPIO 38 (active low), cell voltage on BAT_SENS (GPIO 6, 16 ADC samples averaged)
and 5 V presence (USB or Qi receiver) on PWR_SENS (GPIO 5). Its level comes from a conservative Li-ion curve read under
the board's load (`gw_battery`, gwcore, 7 new native tests: 0 % at 3.40 V, 4 % or less below 3.50 V), so the gateway's
cutting rule (board battery at 4 % or less with no power: blades forbidden) comes well before the cut-off of a
protected cell; while 5 V is present the level is unknown (the pin reads the charger, 4.2 V even with no cell fitted)
and charge full is never known (CHRG not wired to the ESP32). `/status` adds `board` (`tcall` or `s3lipo`) and
`power.battery_mv` (−1 on the T-Call); the IP5306 fields stay on the T-Call only. The refusal text sent to the pilot is
unchanged (the Android gateway's, which the app translates). Olimex build: partition table `ota_8mb.csv` with two OTA
slots of 4,128,768 bytes (2.1 times the T-Call's, rollback and core dump kept; image 1,606,976 bytes, 38.9 %; T-Call
image 1,641,776 bytes, 83.5 %), and the T-Call's ESP-IDF configuration carried over to the ESP32-S3 keys
(controller only without the IDF NimBLE host, no BLE mesh, PSRAM malloc threshold and timer stacks; no
`-mfix-esp32-psram-cache-issue`, which only concerns the T-Call's ESP32). Building one board after the other rebuilds
the Arduino IDF libraries (142 s and 108 s measured instead of 35-37 s). The board needs a **protected 18650** (no cell
protection on the board), its polarity checked with a multimeter, and charges at about 100 mA (about 34 h for an empty
3,400 mAh cell). The diagnostics firmware stays T-Call only. **Nothing was tried on the Olimex board**: not received
yet. 206 native tests (199 before). See [ESP32 hardware](docs/features/esp32-hardware.md) and the
[firmware README](firmware/esp32-gateway/README.md#boards).

**Qi enclosure for the Olimex ESP32-S3-DevKit-Lipo-EA.** The Qi enclosure (`hardware/luba-esp32-qi`) is adapted to the
Olimex ESP32-S3-DevKit-Lipo-EA instead of the LILYGO T-Energy S3, the board the gateway firmware targets with `s3lipo`.
The board clips into a printed cradle without soldering; a protected 18650 sits in a separate holder with a JST plug
(polarity to check with a multimeter); a flexible u.FL antenna is bonded inside the end wall, away from the Qi coil and
the cell; the Qi receiver takes the native USB socket and the USB-UART one is left free for flashing. The inside is
6 mm wider (enclosure 82.2 × 136.2 × 32.2 mm) and the transmitter mount is unchanged. The generator checks the new
parts, cables and antenna distances. README, STL files, 3D viewer and images are updated. Not mounted on the robot yet.
See [ESP32 hardware](docs/features/esp32-hardware.md#contact-charged-enclosure) and the
[enclosure README](hardware/luba-esp32-dock/README.md).

Version 1.17.0 (187): **bumper "alert" at rest of a LUBA 2 AWD 3000X no longer blocks the control**. A 3000X owner
(`Luba-VP`, firmware 1.30.31.19, app 1.16.0) got bumper alerts with no contact and could not drive the robot at all
([DumbyLuba#1](https://github.com/cleborgne-pro/DumbyLuba/issues/1)): in the logs of 2026-10-20 and 2026-10-28 the
bumper slot of `sensor_status` (bits 0–2) reads 1 ("alert") in all 1,663 reports, on the base and while the robot
drives itself back to it, with self-check 10 and no contact code (1014) in its error history, and the joystick, the
route ("Mowing refused: Bumper health alert"), the command cutoff test and the obstacle tests were refused every time.
On a validated model the app now learns a resting value on each connection (`protocol/BumperRest.kt`): when the slot
reads 1 from the connection on and a report arrives with the robot ready, no collision lock (25), no contact code and
no motion driven by the app, every guard sees it as clear (`RobotBle.guardSensors`). An error/obstacle value (2–7), a
contact (1014) and the collision lock (25) still refuse and stop; any other value read during the connection forgets
the resting value until the next connection, so an alert that appears, while driving in particular, stops and
refuses as before, and its refusal now says to check the bumper and to reconnect the robot stopped if the alert stays.
While a resting value is learnt, routes are tracked by the pilot rather than handed to the gateway, whose guards do
not know it. Logged (`bumper_rest_learnt`, `bumper_rest_forgotten`), shown in Service → Obstacle tests ("alert 1 (at
rest)") and Service → Sensors. The LUBA 2 AWD whose bumper reads 0 is unchanged, and so is the model trial of the
other models (DumbyLuba#2). 14 new tests (`BumperRestTest`, `RobotBleBumperRestTest`). Not tried on a 3000X yet. See
[Bumper "alert" at rest of the X series](docs/features/supported-models.md#bumper-alert-at-rest-of-the-x-series).

**Cutting deck kept at its height while driving with the joystick.** On a LUBA 3 AWD, the deck moved while
driving with the joystick ([DumbyLuba#2](https://github.com/cleborgne-pro/DumbyLuba/issues/2)). To receive the bumper
contact, the joystick holds the manual mowing mode with blades stopped (`mow_ctrl_by_hand`, renewed every 500 ms), and
that command always carries `cut_knife_height`, which the robot applies: it was the last height requested by the app,
60 mm after a connection, so a deck set elsewhere went to 60 mm at the first gesture. The joystick and its exit on
release, the STOP, the slow approach and the stationary bumper test now send the height the robot reports
(`HoldHeight`, `RobotBle.holdHeightMm`). The moves with blades stopped had the same fault through the 60 mm default of
`NavConfig` (move to a point and its resume, obstacle bypass, frontal border test, map sync): they keep the
reported height too; the cutting test while moving keeps its chosen height. Reported height
unknown or outside the connected model's range: the last height requested in the app (height setting, blade test,
route), or 60 mm, brought into that range, never an exception. A height setting, a blade test, a route or a cutting
test in progress keeps sending its own target, STOP included. 9 new tests: 5 in `HoldHeightTest`, and on the bench
(deck at 35-50 mm) joystick with release and STOP, height setting then joystick, move to a point and slow approach;
the joystick, move and approach ones failed before the fix, with 60 mm sent. See [manual control](docs/features/manual-control.md#cutting-deck-height-while-driving).
Checked on the test bench only, not tried on a robot yet.

**ESP32 enclosure charged by contacts at the base.** The wireless charging of the ESP32 enclosure is
dropped (decision of 2026-10-27, design record [docs/CONTACT_CHARGING_DESIGN.md](docs/CONTACT_CHARGING_DESIGN.md)).
Two stainless A4 plates (54 × 36 × 1 mm, 20 mm apart) sit flush in a 5 mm lid without a window, each held by a
countersunk M3 screw with an O-ring under the lid and a ring terminal; two stainless spring blades (1.4310, 10 × 0.30 mm,
36 mm free, knee R4 and a 6 mm nose) hang from a new blade holder under the garage roof, on the same M6 rods and roof
bridge (`05_roof_bridge.stl` byte for byte identical). A 25° entry ramp (new `07_entry_ramp.stl`) bonded to the lid end
lifts the blades, which press the plates with 1.26 N (4.2 mm of flexion, holder 3.0 mm above the lid, set with a
gauge). Height window +2.5 / −2.5 mm, tolerances ±24 mm along and ±13 mm across. The 5 V of a USB charger goes through a
PTC at the garage end, the blades and plates, then a USB-C male adapter in the board's native socket with a TVS across
VBUS and GND. The board sits 8 mm lower (snap arms 12 mm), the flange screws become M3 × 14, the receiver patch, foam and
transmitter are gone, and the enclosure sits about 41 mm behind the camera. The generator recomputes and blocks on the
blade forces (0.4–2.5 N with ±20 % stiffness), the stress (0.7 of the yield at the geometric hard stop), the window, the
buckling load, the overlap of each blade on its own plate over the stop tolerances and its distance to the other plate,
the plate layout (screw heads, seal, vent, lid left under the plates, O-ring squeeze), a scan of the knee rolled over
the lid, plates, screw heads and ramp (steps, slopes), the ramp depth and bond, the robot passing under the rigid holder
at the top of the window, the holder (PG7 wall, slot, clamp screws recessed, camera gap), the roof clearance, the rod
travel, the lid height and every part, wire and envelope against the enclosure and each other. The folder is renamed
`hardware/luba-esp32-dock` (viewer `luba-esp32-dock.html`, mode "+ Blade mount", details "Contact charging" and "Blade
holder", blades shown in their docked pose), the six README images are retaken by the new `cad/render_images.py`, and the
README gives the shopping list (about €95–125), cutting, assembly, bench tests, setting, multimeter checks, power budget
and the points to check. Firmware unchanged: `power.vin_present` already shows the contact (comments updated only).
**Nothing was built or tried on the robot.** See [ESP32 hardware](docs/features/esp32-hardware.md#contact-charged-enclosure)
and the [enclosure README](hardware/luba-esp32-dock/README.md).

**LUBA 1: navigation messages addressed to the main controller** ([DumbyLuba#3](https://github.com/cleborgne-pro/DumbyLuba/issues/3)).
Every navigation message (map reading and its acknowledgements, routes, task control, return to base, leaving the
base, map writing) was addressed to `DEV_NAVIGATION`; PyMammotion (`get_msg_device`) does so only for the LUBA 2 and
later models and keeps `DEV_MAINCTL` for the LUBA 1. In the logs of the issue, a LUBA AWD 5000 (firmware 1.10.5.246,
direct Bluetooth) confirmed the 15 map requests but never sent a navigation frame back. The receiver now follows the
detected model (`Commands.navReceiverFor`): `DEV_MAINCTL` for a LUBA 1, `DEV_NAVIGATION` for every other model and for
an unknown robot (unchanged). It is chosen at the Bluetooth connection, for each account robot (name and product key)
and for the docking of the Android gateway; the ESP32 gateway is unchanged (validated LUBA 2 only). The read-only
barrier and the cloud barrier accept a navigation message only when it is addressed to the receiver of the model, and
the `map_start` event logs the receiver used. New tests: receiver per model, both barriers per model, and a LUBA 1 on the
test bench whose simulated firmware only answers `DEV_MAINCTL` reads its map. Not yet checked on a real LUBA 1. See
[supported models](docs/features/supported-models.md) and the [protocol notes](docs/MAMMOTION_PROTOCOL.md).

**Mammotion account number removed from the logs** ([DumbyLuba#3](https://github.com/cleborgne-pro/DumbyLuba/issues/3)).
The robot echoes the Mammotion account number in the `subtype` field of every protobuf reply, and the decoded form of
each received message kept it in clear: a public export carried it in 380 `protobuf_decoded` lines. The anonymized
exports now replace `subtype`, `user_account` / `userAccount` and `preemptAccount` in the decoded messages (sensor
probe `lastPerception` included), in any JSON field (number or string) and in free text (`userAccount=…`,
`subtype: …`); `ANONYMIZED.json` counts them as "account number". At the source, the `protobuf_decoded` event and the
sensor probe no longer write `subtype` at all (raw logs included) and note `accountEcho` instead. New test with a
fictitious number. See [logs and data](docs/features/logs-and-data.md#anonymized-export).

**Failed map reading shown until the next one, and navigation messages logged** ([DumbyLuba#3](https://github.com/cleborgne-pro/DumbyLuba/issues/3)).
A LUBA 1 map reading failed after 25 s ("Map incomplete: map element list not received after 5 requests") but the
user only saw "Reading…": the reason went to the transient status line. It now stays as a warning note in the
*No map on this phone* panel, under the **MY MAP** card and in the **Map** sheet, with **Retry the reading**, until
the next reading, a new connection or the link closing. When not a single navigation message came during the reading
the reason says that the robot did not answer ("no answer from the robot (map element list requested 5 times, no
navigation message received)"). The log adds the navigation receiver and the gateway flag to `map_start`, the first
navigation message of each kind of the reading (`map_nav_rx`), every one the reading does not handle
(`map_nav_unhandled`: sub-message name, sender, receiver, attribute; never its content; at most 40), and the counts
per kind in `map_hash_list_failed`, `map_incomplete` and `map_timeout`. New tests in `MapTransferTest` and on the test
bench (failure kept 60 s, cleared by a new reading). See [map](docs/features/map.md#loading-a-map).

**Mammotion account: device page logged, robot on the older Aliyun cloud explained** ([DumbyLuba#3](https://github.com/cleborgne-pro/DumbyLuba/issues/3)).
"No device in the account" meant an empty `records` list from `/v1/user/device/page` (HTTP 200), not a filtering,
and an error "Mammotion HTTP/API 40400" could not be tied to an endpoint. The device page is now logged
(`cloud_device_page`: IoT domain, HTTP status, API `code`, `total`, number of records, refused or not), and every cloud
error names its endpoint path, never its query: "Mammotion HTTP/API 40400 (/v1/user/device/page)", "code 500
(/device-server/v1/device/work-report/page)". When the page is empty, the app reads once, read-only, the account's
owned devices (`GET https://domestic.mammotion.com/device-server/v1/device/list`, same Bearer token, `Client-Id` and
`Client-Type: 1`, reply `data` = list of devices, as PyMammotion `get_user_device_list`) and logs them anonymously
(`cloud_device_list`: count, devices missing from the page, product key prefixes, model words, short name prefixes).
A robot listed there but not on the page is bound to Mammotion's older Aliyun cloud, which that page does not list
(PyMammotion), and the status says "Your LUBA is on Mammotion's older cloud (Aliyun), which this app does not support
yet; Bluetooth control still works." instead of "No device in the account"; RTK stations and pool cleaners do not
count, and a failed read keeps the former status. New tests with fictitious replies (`CloudOwnedDevicesTest`, two
account scenarios). Not checked against the real account of the issue. See
[Mammotion account](docs/features/mammotion-account.md).

**Contact at the border of the zone: back-off and resume, and a proportionate bypass.** Request of 2026-10-28:
"sometimes the robot is dragged near the limit, leaves its line, bumps into the limit, detects an obstacle and bypasses
it; it should just back off and resume". Every contact during a route is now classified on the Fold from the stopped
pose (`simulation/EdgeContact.kt`, same rule for the local tracking, both gateways and the obstacle simulation).
**Limit**: collision lock (self-check 25) without a contact code with bumper and lift bits clear and the robot centre
beyond the zones or less than 35 cm inside them, or a bumper code with the front edge between 15 cm inside and 40 cm
beyond the drawn border, heading within 75° of it and a drift of at least 8 cm towards it. The robot backs off at
least 30 cm under the lock, waits for the lock to clear and rejoins the same route with the blade-stopped link of a
trajectory exit: no estimated obstacle, no bypass (the 8 bypasses are untouched), no photo, no obstacle proposal,
event `route_edge_contact`, "Bumper contact" in the task history, and the contact recorded on receipt is re-typed
**Border contact** on the map (heatmap only, never a presumed obstacle). A second limit contact within 1.5 m is an
object, and so is a limit contact within 1.5 m of an obstacle estimated earlier in the mission (an Enfer replay
resumed through a 52 m blade-stopped link around it; now three short repairs of 0.8 to 1.6 m); at most 4 per mission;
without any back-off, or when the resume link would exceed 2 m, the obstacle path applies as before; a lock at a
no-go zone still stops. **Object at the border** (front edge at most 60 cm inside): obstacle path with an estimated margin of 0.2 m
instead of 0.3 m. **Detour budget**: after a contact on a cutting pass, a repair whose links exceed
`max(15 m, 3 × cutting skipped)` defers the segment to the end of the mowing when progress is saved (the repair is
kept otherwise, for a transit contact, or if the deferral cannot be routed). On 2026-10-28 the wood pile at the border
of a 2 m corridor cost 79.2 m of links for 14.1 m skipped; the synthetic replay of that corridor goes from 66.2 m to
9.3 m of links with the 0.2 m margin. Bumper and lift bits, the 30 cm deviation stop and the envelope are unchanged;
the pivot tolerance in narrow corridors (B3) and a better estimate for a hedge met in transit (52.8 m kept) stay open.
New tests: `EdgeContactTest`, `EdgeObjectBypassTest`, and cases in `DriftRecoveryTest`, `DifficultiesTest` and
`ObstacleEncounterSimulationTest`. See [border contact](docs/features/obstacles.md#contact-at-the-border-of-the-zone)
and the [plan](docs/TRACKING_TURNS_AND_BORDER_CONTACTS.md). Not tried on the robot yet.

**Curves and rolling U-turns followed along the tangent, without pivots and faster.** Request of 2026-10-28: "improve
the tracking of the computed route further, especially turns and manoeuvres"; that day the rolling U-turns ran at
0.07 m/s, 14 to 15 s each, with 25 cm at the exit. In a curve the tracking now steers along the tangent of the route
at the nearest point (the followed edge ran up to 15 cm ahead on the 2.4 cm edges of an arc, so the 25 cm chord led
the tangent by about 25° and the robot cut inside, then pivoted 3 to 4 times per U), commands the rotation of the curve
directly (feed-forward, curvature 0.25 s ahead), drives the curve at 60 % of the rotation of the speed setting (22 °/s
at most, × 0.7 while the gain is not calibrated) instead of 30 %, pivots inside a curve only beyond 40°, and holds the
curve speed 30 cm after it then speeds up over 50 cm. Only arcs of short edges (under 15 cm) are tracked this way:
straight passes are unchanged (bit for bit) and the bends of polygonal paths, such as the map sync outlines, keep the
former tracking. Mirrored line by
line in the ESP32 gateway (`gw_follow.cpp`, parity vectors in `test_follow`, firmware `gateway-0.5.1`); the Redmi
gateway shares `PathFollower`. Execution bench at 63 %: 13.5 → 9.3 s per rolling U on Potager, deviation p90
17.5 → 3.4 cm, max 19 → 5 cm, 3 → 0 pivots per U; the target of 0.65 × the duration is not reached (0.67 to 0.86
depending on route and speed, the exit costs about 2 s). Whole missions (175 per speed): interrupted 0 / 0 / 3 at
30 / 50 / 100 % as before, mean maximum deviation 0.177 / 0.178 / 0.209 → 0.114 / 0.131 / 0.186 m, durations −0.3 to
−1.7 %. The Turn Optimizer plans curves with the same speed (`PathFollower.curveSpeed`): a rolling U costs
12.8 s against 16.8 s for the pivots at 0.3 m/s, Fast picks it when the passes are 0.7 m apart, Lawn friendly prefers
the rounded loop to two pivots between neighbouring passes, and the Zamboni of Aire de jeux at 0° finds its order. New
logs `route_manoeuvres` (U-turns, loops and curves of the route with their planned duration) and `route_curve_stats`
(duration, median speed and largest deviation of each one, Fold tracking and gateways). Safety thresholds unchanged.
New tests: `RouteManoeuvresTest`, cases in `PathFollowerTest` and `TurnOptimizerTest`, U checks in
`RollingTurnExecutionTest`, opt-in bench `TurnExecutionProfileTest`. See
[TRACKING_EXECUTION.md](docs/TRACKING_EXECUTION.md#curves-tangent-reference-and-feed-forward-2026-10-28) and the
[plan](docs/TRACKING_TURNS_AND_BORDER_CONTACTS.md). Not tried on the robot yet.

**Checks and test runs**: sessions running their full suite at the same time loaded the 10 cores up to 43 and made every test up to four times slower. A test run now waits for a test slot shared by every worktree of the machine (`-PtestSlots=N`) instead of competing for the processor; `tools/check.sh quick` also leaves out the Zamboni, orientation, spiral, start transit and turn style sweeps (about 80 % of the test time), which `tools/check.sh planner` runs on their own; `tools/check.sh` uses the Fold variant like `tools/deploy.sh` (one variant compiled and tested instead of two); the Gradle build cache is on, so a new worktree reuses what was already compiled and tested. The gateway tests that waited 4 to 8 real seconds now wait up to 15 to 30 (no cost when they pass), and the robot bench also waits for the route preparation threads before advancing its virtual time; both failed on a loaded machine.

**Shorter planner sweeps and selective deployment tests**: `tools/deploy.sh` runs the planner sweeps on the reference map only when the branch touches the planner (`map/`, `planning/`, `simulation/`, `obstacles/`, test resources, build files; `DEPLOY_FULL_TESTS=1` forces them). The reference map check is split by mode (`ReferenceMapPlannerZamboniSpiralTest` for Zamboni and Spiral) and the Zamboni spacing sweeps get their own class (`ZamboniQaSpacingTest`), so that the two test processes share them. Fewer redundant cases, every zone and every dimension kept: the mixed border/no-go passes (2/4, 4/2) at 25 cm only, the Zamboni determinism checked at 25 cm and on the first session, the Zamboni manual angles of the QA reduced to 0° and 151° (every 15° stays in `ZamboniManualAngleReproTest`). The robot bench watchers read every event logged since their previous tick (`RobotBench.newEvents`) instead of the last 20 or 40: on a loaded machine more lines came between two ticks and `RobotBleBlockageTest` missed the "route repaired" event of a bypass that had taken place.

**Faster quick checks and builds**: the event log keeps its current part open between lines and reads the free disk space every 256 KB instead of opening the file, its external copy and the file system statistics for each line; the robot bench waited for this writer during more than half of its tests (`RobotBle*` classes 129 s → 73 s, also less work on the phone). Without the planner sweeps (`-PlubaQuickTests`: `tools/check.sh quick`, deployments that leave the planner alone) the tests run in four processes instead of two, their longest classes waiting in real time: 5:04 → 2:58 for the quick tests. The Dalvik register check of the Fold APK is up to date while the APK is unchanged (an up-to-date build: 14 s → 0.8 s) and, when it runs, skips the library dex files and the disassembly (11 s → 1.7 s, same methods and counts).

Version 1.18.0 (188): **adaptive speed, return lanes to the base and return on confirmed rain**. Routes computed
without a button, a zone painted from Mow, shorter resumes after a trajectory exit, live camera and robot error labels
working again in the published app, robots on Mammotion's older Aliyun cloud, a full log that no longer stops the
robot, and ESP32 gateway firmware gateway-0.6.0 (battery level, start reason and journal, Gateway restarted alert).

**Faster builds and deployments**: the Fold variant no longer runs the "lint vital" analysis that Android runs on every assembly of a non-debuggable variant; it took 30 s for a one-line change and slowed the dexing running next to it (assembly 55 s → 11 to 14 s, `tools/check.sh quick` included), while `tools/deploy.sh` and `tools/check.sh full` keep the complete `lintFold`, which reports every fatal issue; the release variant keeps it. Lint no longer analyses the unit test sources (1 min 14 s of CPU at each deployment, competing with the tests): deployment without the planner sweeps 4:51 → 4:02 on a loaded machine. `tools/deploy.sh` starts the new ADB session before the build, so the wireless devices reconnect while Gradle works (no extra 3 s wait when they are already back), and installs every device at the same time, each output line prefixed with its serial number (the Redmi gateway spends about 65 s in dex2oat).

**Zamboni along slanted borders**: most Zamboni U-turns stayed pivots along slanted or curved borders, since a rolling U-turn was only tried with both passes shortened alike, which leaves the shortened parts unmowed where the pass ends are staggered. Zamboni now also computes an oblique U-turn: the longer pass is shortened more (2 × 0.35 m × stagger / distance between the passes), so that the straight part of the U runs along the border within the pass ends, checked like the passes. The acute corner by the longer end, which a 0.35 m arc cannot reach, is left unswept up to 0.3 m of pass (about 0.06 m² per U-turn at 30°) and counted in the cost of the order; passes shorter than 1.5 m once shortened keep the pivots, and a route left without a safe order by them is computed without them. Reference map at 25 cm: U-turns without pivot in the regular cells 38 → 69 %, pivots ×0.81 → ×0.59 of Zigzag, wear ×0.94 → ×0.86, coverage within 0.15 point of Zigzag, missions −3.9 to +0.7 %, mowed part after a stop more in one piece (0.89 → 0.92); a user's lawn with a long slanted side: 25 of 68 → 52 of 71 on its main zone (coverage 99.99 → 99.85 %, mission −1.0 %). Other modes unchanged. It replaces the turn band setting added earlier in this version (perimeter loops along the boundary), which cost up to 1.2 point of surface and up to 15 % of mission time. See [Zamboni](docs/features/mowing-preparation.md#zamboni-experimental) and [ENGINE.md](docs/path-planning/ENGINE.md#oblique-u-turns). New tests: `TurnOptimizerTest` (oblique U), `CoveragePlannerTest` (rectangle at 30°), tighter bounds in `ZamboniReferenceTest`.

**Repository audit (2026-10-30)**: the tooling, build, security and diagnostics recommendations are applied. Tooling: a version catalog (`gradle/libs.versions.toml`) with Renovate, ktlint with a reduced rule set and `.editorconfig`, and a GitLab CI pipeline (lint, quick tests, home server, relay web page). Build: the published release is minified and resource-shrunk (R8 keep rules in `app/proguard-rules.pro`), and both `tools/publication/export-public.sh --verifier` and `tools/publication/release.sh` build, test and lint the release variant; test slots are shared by worktrees and derived from the cores; Gradle runs projects in parallel with the configuration cache. Performance: the Compose compiler knows the UI lists and maps are stable, and a property test checks that every published route stays inside the free area on random maps. Time is injected: `Clock.now()`/`Clock.elapsed()` replace the scattered `System.currentTimeMillis()`/`SystemClock.elapsedRealtime()` calls of the business logic, so a test drives time instead of sleeping. Security: the Agora Web SDK is vendored under a Content Security Policy that refuses remote scripts, the obstacle-photo bridge bounds its base64 payload, plain HTTP is limited to the local network (runtime `LocalNetwork` guard for the gateway and the home server, external domains refuse cleartext), and the home server binds to loopback unless `--lan` is given. Diagnostics: the Service screen aggregates the launch's STOP requests, failures, link losses and average route preparation from the event log; `WRITE_SECURE_SETTINGS` and the local-network threat model are documented in `SECURITY.md`. The dated reports are indexed in `docs/README.md`, and the instrumentation runner (`PlannerDeviceBenchmark`) is documented in `CONTRIBUTING.md`. The remaining structural work (splitting the 7 800-line `RobotBle` into its six collaborators, per-domain UI flows, a Baseline Profile, replacing the unmaintained Paho MQTT client) is tracked in the audit.

**Readability and test guard rails**: the 663 inline fully-qualified names of the main sources (`fr.luba.poc.planning.RoutePlanning.coverage(…)`) are plain imports again, in 110 files; ktlint cannot rewrite them on its own, so the rule is stated in `CONTRIBUTING.md`. `BilingualTextGuardTest` fails the build when a French literal is assigned directly to a shown text, or when the English argument of `tr()` carries an accent: the bilingual rule of `CONTRIBUTING.md` now has a test instead of relying on review. JVM tests bound their timeout to 15 minutes (the reference sweeps went from 30 and 60 minutes), so a hung test fails the run instead of holding the machine for an hour. The home-server macOS installer starts the service with `--lan` (the new loopback default would otherwise make the phones unable to reach it) and its test checks the flag.

**Audit follow-up, targeted fixes**: the Mammotion account MQTT connection no longer uses Eclipse Paho (unmaintained since 2019): `MqttSubscriber` is a minimal MQTT 3.1.1 subscriber written for the only use the app has (TLS with SNI and host-name check, user name and password, clean session, QoS 0 subscriptions, reception at any QoS with the required acknowledgements, keep-alive pings, broker silent for 1.5 periods = connection lost); it never publishes, the cloud stays read-only for the robot. It is tested byte by byte against a scripted broker (`MqttSubscriberTest`); the connection to the real Mammotion broker is still to be checked from the Account screen. The non-null assertions (`!!`) of the command and link paths are gone: the Follow/Mow buttons of the simulation read the route once and do nothing if it was cleared meanwhile, the gateway STOP and confirmed writes keep their confirmation queues instead of re-reading a nullable field, the cloud return and update trackers no longer assert their state. A background link service that Android refuses to start or stop is now written to the event log instead of being ignored. Home server: each database connection runs one explicit transaction (autocommit driver mode, `BEGIN`/`COMMIT`, rollback on any error), the snapshot ingestion takes the write lock with `BEGIN IMMEDIATE` before reading, and the schema is created statement by statement.

**Robot model split and code guidelines**: `RobotBle`, the view model of the connected robot, went from 7 756 to 2 190 lines. It keeps the link, the command queue and its `send()` barrier, the stop and the shared state; each activity moved, unchanged, into a collaborator of its own (route missions, moves and navigation tests, recovery after a stop, safety tests, blades, manual driving, frontal border test, firmware mowing observation, diagnostic campaign, alerts, task history, difficulties, obstacle photo, sensor probe, signal surveys, calibration). Screens keep calling `RobotBle`, whose public functions delegate in one line. The app shell (navigation bar, STOP bar, keep-screen-on, background search) now follows `RobotShellUi`, a projection of the robot state without the telemetry, and only the page content follows the full state: the shell no longer recomposes at every position (5 Hz while a route is tracked). New [code guidelines](docs/CODE_GUIDELINES.md) describe this structure and the Kotlin, size and test rules; `CodeGuardrailsTest` enforces the mechanical ones (no empty `catch`, no `System.currentTimeMillis()` outside `Clock`, no `GlobalScope`, no inline `fr.luba.poc.x.Y`, `!!` and `Thread.sleep` counts and large file sizes that may only go down, new files under 800 lines). No behaviour change intended: the full quick suite passes, the split itself was not tried on the robot.

**Presumed obstacles on the map**: presumed obstacles (repeated or recent bumper contacts) avoided by route preparation
appeared in the mowing preview but not on the map when the Obstacles layer was off, and tapping one only opened its
nearest contact. They are now drawn and tappable whenever routes avoid them, and open their own card: contacts, last
contact, latest contact (photo), exclusion size prefilled with the estimate, **Dismiss** or **Save the obstacle** at
its center, then edited like any saved obstacle. New tests in `ObstacleSelectionTest`.

**Live camera playing again**: since the repository audit of 2026-10-30, the camera stayed on "Video SDK missing" and
no stream ever showed (live view, Camera page, obstacle photo). The vendored Agora SDK is referenced relative to the
player page, whose HTTPS origin (`appassets.androidplatform.net`) is not a real host: nothing served it, so the SDK
never loaded. The WebView now serves the files of `assets/camera` under that origin (and only them). The page's
Content Security Policy also blocked the stream once the SDK loaded: Agora edge servers listen on their own ports
(`wss://<ip>.edge.agora.io:<port>`, refused without `:*`), its fallback domains (`*.sd-rtn.com`) and its blob worker
were missing. See [CAMERA.md](docs/CAMERA.md). Tests: `CameraControllerTest`.

**Shorter quick checks**: the quick tests (`tools/check.sh quick`, deployments that do not touch the planner) take about 2 minutes instead of 3 min 20 s (121 to 125 s of test run instead of 195 to 202 s, measured one after the other on 2026-10-31). The reference-map tests of 3.5 s or more that only use the map, planning and simulation packages (`FastPipelineTest`, `OptimizedModeTest`, `ObstacleBypassTest`…, 170 of the 600 s of test classes) join the planner sweeps: they run in `tools/check.sh planner` and `full`, and in every deployment that touches the planner. That only pays off because the real-time classes stopped holding a test process: the gateway autonomy tests run their methods at the same time (`ConcurrentMethods`; `GatewayAutonomyTest` 114 s → 34 s), and the robot bench no longer reads the stack of every worker every 2 ms (30 000 JVM safepoints a second, which also stopped the route computations it was waiting for) nor sleeps 2 to 5 ms between two checks, which macOS stretches to 11 to 36 ms outside an interactive app (`RobotBleIncidentsTest` 40 s → 15 s, `RobotBleTonteTest` 36 s → 11 s run alone). The bench now also waits for coroutines dispatched but not started yet and for any app code computing in the background, so faster virtual steps do not run ahead of a route repair on a loaded machine.

**Build outputs out of the Spotlight index**: Gradle writes to `build.noindex/` (`app/build.noindex/` for the APK, test results and reports) and the Kotlin compiler state to `.kotlin.noindex/`, instead of `build/` and `.kotlin/`. Spotlight skips any folder whose name ends in `.noindex`; it was indexing the thousands of class, dex and test result files of every build (`mds` at 40 to 55 % of a core during the test runs of 2026-10-31), in every session worktree. No exclusion to set by hand on each machine. Scripts, CI artifacts and documented commands use the new paths; the publication scripts also clean the old ones. `~/.gradle` and the project `.gradle/` stay indexed: add them to Spotlight's privacy list if needed.

**Maintainability pass (2026-10-31)**: the code rules of [CODE_GUIDELINES.md](docs/CODE_GUIDELINES.md) are applied
beyond the planner. Non-null assertions (`!!`) go from 70 to 31: the remaining ones are all in planner files
(`planning/`, `CoveragePlanner`, sweeps, `simulation/`), to be removed with the next planner change and its
reference map sweeps. They give way to local values that the compiler can check (rain decision, map editors,
gateway panel, replay, alert deduplication), `?:` fallbacks and `checkNotNull` with a reason; the cut height check
written three times becomes `CutHeightRange.requireHeight`. The map correction editor (926 lines) leaves its panels
to `MapCorrectionPanels.kt` and falls under the 800-line limit. `RobotBle.receive` (248 lines) now lists one named
handler per domain, in the same order; the BLE map reading moves to its own collaborator `RobotMapReader`, and the
telemetry quality counters of the diagnostic campaign to `TelemetryStats`, which owns them (nine fields of `RobotBle`
written by `DiagnosticCampaign` before); `RobotBle` goes from 2 190 to 2 128 lines. `CodeGuardrailsTest` now also
checks the function size rule (150 lines for a new function, ceilings for the eleven longer ones). One change seen
in the log only: a failure to cache the base read from the robot is logged (`map_cache_error`) instead of ignored.
The mowing history, zone directions and task track files, and their writer coroutines, move from `RobotBle` to
`TaskHistoryRecorder`, their only user (`RobotBle`: 2 069 lines); a history or zone directions file that cannot be
written is now logged (`local_save_failed`) instead of ignored (test: `TaskHistoryFilesTest`). The two empty
`catch` blocks still tolerated in the planner say why the failure is ignored (comments only, reference map sweeps
run), so the empty catch rule has no exception left.

**Shorter end-of-session checks and publications**: the planner sweeps on the reference map are a Gradle task of
their own (`testFoldPlannerSweeps`, `testReleasePlannerSweeps`) instead of a filter of the unit test task, so a full
suite after a quick check only adds the sweeps instead of running the 2 200 other tests again. `tools/check.sh auto`
is the check of deployments and of `.agentdeck/session-check.sh` (new, run by `session.sh finish` after the rebase):
a branch rebased on `main` then deployed passes the finish check with every task up to date. A version bump in
`app/build.gradle.kts` no longer counts as a planner change. Publication: `release.sh` no longer runs the unit
tests again on the tree that `export-public.sh --verifier` already tested, builds the ESP32 firmware while Gradle
builds the APK, keeps PlatformIO (about 7 GB of pioarduino packages) in a persistent cache instead of a temporary
folder, pins `pioarduino` 6.2.0 in the platform's own Python environment (it installed 6.2.0.post1, which the
platform then refused after a 7-minute build) and runs esptool from that environment; both scripts keep the Gradle
daemon. On a dry run with a warm cache, `release.sh` takes 40 s instead of about 10 minutes. `.agentdeck/session-bootstrap.sh` copies `local.properties` into new
session worktrees.

**Imports instead of inline library names**: 340 inline fully-qualified library class names (`kotlinx.coroutines.Dispatchers.IO`,
`android.os.Build.VERSION.SDK_INT`, `java.util.Base64`…) in 91 files, and 179 function calls (`kotlin.math.abs(…)`,
`kotlinx.coroutines.withContext(…)`) in 63 files, become imports. The 56 left are in `MainActivity.kt` (changed by
another session at the time) or clash with a project or local name (`Color`, `delay`); `CodeGuardrailsTest` keeps them
as a ceiling that may only go down. File size ceilings no longer count import lines, so that importing a name never
counts as growth. No behaviour change.

**Gateway panel split by role**: `GatewayPanel` (216 lines) keeps the role choice and the gateway option of the pilot,
and hands the rest to `GatewaySideGroups` (this phone is the gateway) and `PilotSideGroups` (pairing, gateways on the
Wi-Fi, connection, routes, updates), which share the settings and the last message through `GatewayPanelState`. The
moved code is unchanged; `GatewayPanelTest` checks the groups of each role and the shared settings, before and after
the split. No visible change.

**Camera host split by concern**: `CameraHost` (279 lines) keeps the player creation and the thumbnail, and calls
`StreamStartEffects` (player loading, channel join, first frame timeouts, 4G refresh), `ObstaclePhotoEffects`,
`LiveCameraEffects` (live view supervision, background cut) and `FrozenFrameWatchdog`, in the same order. The effects
are moved unchanged; every state they read during composition is Compose state, so each part still recomposes when
it should. `CameraHostTest` (obstacle photo without an account, live view blocked reason) passes before and after.

**ESP32 gateway battery level on the T-Call**: the level no longer reads 100 % for hours then falls to 0 in a few steps. The four LEDs of the IP5306 are spread inside the current step from the time spent in it (`gw_battery_steps`): never outside the raw step, 90 % of the step at most so the gauge still announces the next one, 5 % at least while a LED is lit so the cutting rule (4 % or less) triggers where it did. The duration of each step is learned across discharges and kept in non-volatile memory; with external power the raw step is reported. `/status` adds `power.level_step` (raw step). 12 native tests (`test_battery_steps`); firmware not built nor tried on the board in this session.

**ESP32 gateway**: `/status` and the boot line on the console give the reason of the last start (`reset_reason`: power on, software restart, crash, watchdog, brownout, reset button), to tell a crash from a supply that sags when the board restarts by itself.

**ESP32 gateway journal**: `http://dumbyluba-esp32.local/log` (or `log` on the console) tells afterwards why the board stopped or restarted by itself on the robot, without a console. The last 8 starts with their reason and how the run before each one ended (duration, last seen, battery level, battery or external power, Wi-Fi, robot, lowest internal heap), kept in non-volatile memory so a battery that ran out still shows; the last console lines of the previous run (gateway lines, NimBLE and ESP-IDF log, ROM output), 4 KB kept in RTC memory through a crash, a watchdog or a restart. The code, the pairing link and the access point password stay on the console only. Serial `crash` command to check it. Tried on the T-Call: software restart, deliberate crash, reset through EN; 10 native tests (`test_journal`).

**Compose tests run again in every check**: the 63 Compose tests of 16 classes (map, preview settings, history, camera,
gateway panel, map sync, manual recording…) were skipped by `tools/check.sh`, the deployments and the CI since these
moved to the fold variant on 2026-10-29: they only ran in debug, the only variant with the test activity. They now
declare that activity to Robolectric (`withComposeTestActivity`) and run on any variant; `CodeGuardrailsTest` refuses a
test skipped by build type. Run again, they all pass after the splits of 2026-10-31, except `DrivenRecordPageLayoutTest`
when a camera test ran before it in the same process (blocking reason left in `LiveCamera`): it now sets it. No app change.

**Updates row on a development build**: on a development build (fr.luba.poc, Fold), Me → About → Updates showed the
newer published version but a tap only checked GitHub again, so nothing seemed to happen. When the published release is
newer than the installed version, the row now opens its release page, and says that the published app is a separate app
installing next to the development build (its own data). An app missing to open the page is now reported instead of
ignored. Fix of 2026-10-24 left on its branch, brought onto the current code.

**Android lint without warnings**: the 101 warnings and 39 hints of `lintFold` are fixed. Compose number states without
boxing (39), preferences written with core-ktx `edit { }` and `toUri()` (57; the four writes whose result is checked go
through `commitNow { }`), `Modifier` first among the optional parameters of the shared components (304 calls name the
moved argument), a single adaptive icon file with its monochrome mask (`mipmap-anydpi`), robot photos in
`drawable-mdpi` (same density as before, so the same size on screen), explicit backup rules for Android 12 and later
(no cloud backup, as before). The deliberate cases say why where they are: cleartext on the local network, the splash
icon and the illustration at their size, objects that hold only the application context, a cheap free space check.
Dependency versions are left to Renovate (`app/lint.xml`). A new lint warning now fails the check
(`warningsAsErrors`). No behaviour change.

**Imports in MainActivity**: the 38 inline library names left in `MainActivity.kt` (`android.content.Intent`,
`androidx.compose.ui.window.Dialog`, `kotlinx.coroutines.delay(…)`…) become imports. 17 remain in the app, all clashing
with another name in their file (`Color` of Android and of Compose, a local `delay`) or inside a string (permission
and broadcast names); `CodeGuardrailsTest` lowers its ceiling from 56 to 17. No behaviour change.

**Robots on Mammotion's older Aliyun cloud** ([DumbyLuba#3](https://github.com/cleborgne-pro/DumbyLuba/issues/3)): the robots sold before 2025, LUBA 1 among them, stay bound to Mammotion's former cloud run by Aliyun, which the device page of the Mammotion cloud does not list; such an account showed "No device in the account", then "Your LUBA is on Mammotion's older cloud (Aliyun), which this app does not support yet". When that page is empty, the app now signs in to the Aliyun cloud from the Mammotion session, as PyMammotion does (authorization code, region of the account's country, open account sign-in, app identity of the phone, IoT session; every request carries the Aliyun API gateway signature, region endpoints accepted only under `aliyuncs.com`), lists its robots ("1 LUBA in the account (older Aliyun cloud)") and reads them like the others: map, position, battery, details and native return go through Aliyun's `thing/service/invoke` behind the same `CloudReadOnly` barrier, the answers arrive on the Aliyun MQTT broker (TLS trusting only the Aliyun IoT and GlobalSign roots, account bind with the IoT token, the only message the app publishes, to the broker and not to the robot). Shares are never accepted, nothing is bound or unbound; "account in use by another session" (bind 2152) asks to close the Mammotion app. When the Aliyun cloud cannot be reached, the status gives the reason and asks for the diagnostics export; the log keeps each request of the chain (path, domain, HTTP and API codes), the robots found and the bind code, never a token, a code or an identifier. Checked against a simulated cloud and vectors of the reference signatures (`AliyunSignatureTest`, `AliyunCloudTest`, `AliyunBrokerTest`, new cases in `CloudViewModelTest` and `MqttSubscriberTest`); not tried on a real LUBA 1 yet. See [Older Aliyun cloud](docs/features/mammotion-account.md#older-aliyun-cloud).

**Robot error labels in the published app**: since the published APK is minified (2026-10-30), R8 moved `RobotErrorCatalog` to another package, where the table of the 664 Mammotion codes, looked up next to the class, was no longer found: every robot error showed "code not in the Mammotion table", without advice, in the unknown category (only lift and bumper codes kept theirs). The table is now loaded by absolute path, checked in the minified APK. The development (Fold) build, not minified, was not affected. Same fix for the Aliyun root certificates added in this version. New test in `RobotErrorCatalogTest`.

**Shorter resume after a trajectory exit**: once the robot had strayed from its route (deviation beyond 30 cm, chassis
outside the safe corridor, border contact), the blades-off link always went back to the route level with the
interrupted spot whenever that link was safe. A robot 30 cm beside its pass made two pivots of about 90° to come back
sideways next to itself, and a robot that went past the end of its pass turned round to drive back to the corner, then
made the U-turn. Entries up to 1 m further on now compete on their cost (`DriftRecovery.rejoinSeconds`: driving and
pivot time of the link at the robot's measured pivot rate and stop time, minus the stretch of the route it skips, plus
2 s per skipped cutting metre): the robot meets its pass about 1 m further on with a slight angle, or heads straight
for the next pass. Entries further on (up to 4 m) are still only used when none of these is safe; repeated exits at
the same spot still rejoin at least 1 m further each time. Same rule on the Fold, for the gateway's resumes and in the
obstacle simulation.

**Disturbance bench**: `DisturbanceBenchTest` plays a garden-sized route with the actual mowing tracking on disturbed ground (cross-slope, slope towards the border, pivot slide, wheel held by a branch, wet patch, wheels spinning on a branch or a root, RTK degraded under a tree, branch lying across a pass) and measures how the mission ends and how far the chassis goes beyond the drawn border; `SimulatedRobot` gains a ground model (traction, drift, yaw) and the obstacle simulation a free outline and a position noise that depends on the place. The obstacle simulation now handles a presumed blockage (wheels turning without moving for 3 s) like real mowing, with an estimated obstacle in front of the robot, a back-off and a bypass, instead of ending the mission. The seven points the bench found (degraded RTK stops the mission, no recovery from a drift out of the border loop, symmetric tolerance next to the border, pivots of the border loop sweeping 11-13 cm beyond it on flat ground, steady cross-slope, creeping uphill read as a blockage, a branch that lets go still costing a bypass) are listed in [DISTURBANCE_BENCH.md](docs/DISTURBANCE_BENCH.md).

**Paint a zone from Mow**: painting the part of a lawn to mow is now chosen in Map → **Mow**, at the zone choice: **Whole zones** / **Paint a zone** at the top of the panel, then **Paint / Erase / Move**, brush size, undo and clear right on the map (one finger paints, two fingers move the view), the retained area outlined in orange ("33.2 m² outside no-go zones · 1 painted zone"). **Next** opens the usual task: the painted pieces are its zones ("1. Painted zone 1"), with every mode and setting, the route preview, the simulation, the start and the resume ("Partial mowing interrupted"); the route is still prepared and checked on the unchanged robot map, blades kept running inside the painted pieces, 80 % minimum coverage. A start chosen in the preview is not saved for a painted zone. The Service → **Trial mowing (painted zone)** page leaves the Service summary: renamed **Finishing the gaps**, it only hosts the finishing opened from a mowing report. Before, the map gestures and the path of the move to a point leave `MapScreenContent` (`MapGestures.kt`, `PointPlanEffect`), without behaviour change. New tests in `PaintedZoneTest` and `MapPaintedZoneTest`. See [Paint a zone](docs/features/mowing-preparation.md#paint-a-zone).

**Adaptive speed and narrow passages**: the travel speed becomes a ceiling, lowered where precision matters more than
pace. Narrow passages (the robot centre cannot keep 50 cm from both sides) and the transit band of a **Danger** border
portion are driven at 60 % of it, the difficult areas of the difficulty heatmap (repeated contacts, slides, blockages)
at 70 % (precision mode), and the RTK solution counts live: 60 % in float, 50 % in single, without RTK or without an RTK
report for 10 s. The slowed stretches are computed with the route on its geometry, so a long transit edge is only
slowed where it crosses the area, from 50 cm before it; never below about 0.1 m/s (the LUBA 2 creeps below and a slope
reads as a blockage). Same rule for the tracking from the phone, the Redmi gateway and the ESP32 gateway: the stretches
travel with the route (optional trailing field of the leg, ignored by an older gateway); the simulation drives them at
the same speed and the route preview lists them ("Slower: 12 m (narrow passages 4 m, near Danger borders 8 m)").
Through a narrow passage, the transit now keeps to the middle instead of grazing one side at the safety margin: the
shortest path is searched in the passage shrunk by 30, 20, 12 or 6 cm, the widest that still connects within 50 cm or
5 % of extra length. Around the bend of a 95 cm passage, the robot centre passes 0.43 m from the inner corner instead
of 0.31 m. See [adaptive speed](docs/features/real-mowing.md#adaptive-speed). Tests: `AdaptiveSpeedTest`,
`NarrowPassageCentringTest`, `LegRunnerTest`, ESP32 `test_autonomy`. Not tried on the robot.

**Return lanes to the base**: the returns no longer all drive the same last metres in front of the base, where the
wheels wore a rut. They alternate between the direct return and four lanes through a point 3 m in front of the
approach point, shifted 0.8 or 1.6 m sideways; each lane costs its extra length, 4 m per use among the last 6 returns
to this base and 2 m per metre through a difficult area, and a lane more than 3 m (or 15 %) longer than the direct
return is not used. The lanes of the last 12 returns are kept per base between launches. Final return, recharge and
end-of-hours returns, **Recharge** and the return after a mowing finished during a recharge; same route checks as
before; the simulation keeps the direct return for its estimate. On a 20 × 14 m lawn, five returns from the same corner
used the five lanes, at most 1.2 m longer. See [return lanes](docs/features/real-mowing.md#return-lanes-to-the-base).
Tests: `ReturnLanesTest`. Not tried on the robot.

**Return to base on confirmed rain**: the rain decision can now act. With **Return to base on confirmed rain**
switched on (Service → Rain and weather → Settings; off by default, the radar thresholds are not calibrated on real
showers yet), confirmed rain stops a mowing like the end of the working hours: blades OFF, return along the recharge
route, official docking, progress kept. On the base the robot waits; stale weather is never taken for dry weather. The
mowing resumes by itself once the decision is back to dry (30 min without rain) and the robot has waited 30 min on the
base, at most twice per mowing, given up after 6 h or 3 refused resumes (then resume by hand). Monitoring, imminent
rain, an isolated echo or a forecast only raise the usual alert. See [rain return](docs/features/rain-and-weather.md#return-to-base-on-confirmed-rain).
Tests: `RainReturnTest`, `RobotBleRainReturnTest` (simulated robot: rain, return, wait, resume). Not tried on the robot.

**Switches for the smart features**: Map → **Mow** → **Task settings** → **Smart features** groups one switch per
optional feature, shared by all tasks and kept between launches: **Adaptive speed** (on by default; off, the travel
speed applies everywhere, RTK included, also on the Redmi and ESP32 gateways, which receive the switch with each route),
**Return lanes** (on by default; off, every return to the base is the direct one) and **Return to base on confirmed
rain** (off by default; the same switch as in Rain and weather, available once rain monitoring and the garden position
are set). The centring through narrow passages stays on (route computation). Tests: `AdaptiveSpeedTest`,
`ReturnLanesTest`, `LegRunnerTest`, `SmartFeaturesGroupTest`, ESP32 `test_autonomy`.

**Routes computed without a button**: the route is computed as soon as its page opens and again after every change,
the computation in progress being abandoned. Map → **Mow** → **Task settings**: computed on opening and about 0.4 s
after every change of a setting that shapes the route (zones, mode, direction, spacing, borders, heights, speed…); the
settings stay editable during a computation, the footer shows "Computing the route · stage" then "Route ready", and
**Route preview** shows the route (computed again after a failure); closing the task pages abandons a computation in
progress. A map, obstacle or base change during a computation no longer refuses the route with "Map changed:
recomputation required": the route of the new inputs is computed. Service → **Finishing the gaps** and **Border
following** lose their **Compute** button: the route is prepared on arrival, without waiting for the robot to be
connected (the Compute button required it, idle, and stayed greyed otherwise), and again after a change of the spacing
or offset, the obstacles or the start (robot charging or not); its stage or refusal shows just above **Mow**. The
finishing route was also dropped whenever the page map differed from the robot's ("Gaps or settings changed during
computation: compute again"). Tests: `MowDebugFinishingTest`, `MapPreviewSettingsTest`, `MapPreviewChainedSettingsTest`.

**A full log no longer stops the robot**: the Fold test of 2026-11-02 wrote 37 to 70 MB/h while connected, 84 % of it
raw received frames and the full text of the reports the robot sends every second; the 256 MB per launch would have
been reached after 4 to 6 h, and a full log sent a STOP, closed the link and refused every start until the app was
relaunched. Raw frames are now written only when their message fails to decode, and the four periodic messages (status
report, `systemUpdateBuf`, `bidire_comm_cmd`, Wi-Fi status) in full every 10 s (every minute when unchanged; each
report still gives its `telemetry` line), everything during a sensor capture: replayed on that log, 14 MB instead of
101 MB. Beyond 256 MB the oldest parts of the launch are deleted (the first one is kept), the logs of the earlier
launches are kept up to 256 MB together (they were never deleted), and on low disk space they are deleted before the
log gives up. The ADB copy keeps its latest parts instead of stopping at 96 MB, and the Mammotion account screen logs
in its own `cloud-` folders, so it no longer pushes robot launches out of the copy. See
[logs](docs/features/logs-and-data.md). Tests: `FrameLogFilterTest`, `LogRetentionTest`, `EventLogExportTest`.

**Mowing report of an interrupted mowing**: on the Fold on 2026-11-02 the report said "40 % longer than planned · 1
more recharge than planned" for a task whose estimate did include its recharge. The recharges due were counted as if
the recharge came at the end of the route, and the duration took a share of the planned charge while the actual
duration counted the whole one. The estimate up to the part mowed is now its run time plus the recharges it places
before that point, each with its whole charge; a mowing that recharged before that point without exceeding the
recharges of the whole estimate says "Recharged sooner than planned", and when the recharges differ the duration
verdict adds the deviation of the time off charge alone ("(driving +45 %)"). See
[mowing report](docs/features/mowing-history.md). Tests: `MowingHistoryTest`, `TaskHistoryTextTest`.

**Gateway restarted alert**: on 2026-11-02 the ESP32 gateway restarted on power cuts every few seconds (`power on`,
up 4 to 6 s at each answer), which only its `/log` page showed. It now sends each pilot that connects a `start` event
with its boot number, reset reason, uptime and the last state of the previous run (logged as `gateway_start`), and the
app raises a **Gateway restarted** warning when the boot number changed since its previous connection for a reason not
asked for (power cut, brownout, crash, watchdog). See [notifications](docs/features/notifications.md). Tests:
`GatewayStartReportTest`, ESP32 `pio run -e tcall` and `pio test -e native` (243 of 243). Gateway firmware to flash.

**Shorter wait before the gateway takes over**: on 2026-11-02 the robot stood still 2.1 s before the base exit and
2.6 s before the first tracking handed to the ESP32 gateway, the time to upload the guard surfaces and the route. A
route started on the base now sends them as soon as it starts, robot still docked; an upload in progress is awaited
rather than sent twice and a route equal to one already sent (a sub-list of the same edges, as for each cutting
height) is no longer sent again. Not tried on the robot. See [autonomous gateway](docs/AUTONOMOUS_GATEWAY.md). Tests:
`RemoteLegsUploadTest`.

**Weak gateway Wi-Fi advice**: when the robot itself receives the Wi-Fi at least 10 dB better at the same place, the
disconnection and reconnection messages point to the gateway's antenna and its place on the robot rather than to the
distance to the access point (2026-11-02: −70 dBm on the ESP32 against −56 dBm on the robot). See
[gateway](docs/features/gateway.md). Tests: `GatewayHealthStoreTest`.

Version 1.19.0 (189): **Zamboni U-turns along slanted borders and the older Aliyun cloud at its own pace**. Zamboni
blocks setting, narrow passages mowed, spiral from the centre starting at the centre, firmware updates that can be
turned off, and Aliyun commands paced to avoid HTTP 429.

**Older Aliyun cloud at its own pace**: on a LUBA 1 (DumbyLuba#3, 2026-11-02) the map reading stopped at once on
"Mammotion HTTP/API 429 (/thing/service/invoke)": the Aliyun API gateway refuses the pace the Mammotion cloud accepts
(three commands at once, then one a second and a keep-alive of two every 5 s). Aliyun commands are now sent one every
2 s at most, the keep-alive every 15 s, and a 429 pauses them 60 s (doubled at each 429 in a row, up to 240 s, as
PyMammotion) before the command is sent again, twice at most, the status saying "Aliyun cloud: too many requests, next
try in N s" instead of failing. Checked against a simulated cloud only. See
[Mammotion account](docs/features/mammotion-account.md#older-aliyun-cloud). Tests: `AliyunRateLimitTest`,
`AliyunCloudTest`.

**Firmware updates can be turned off**: **Offer firmware updates** (Me → Mammotion account → Software, on by default,
kept for every robot and after sign-out) shows the available version without the **Update to X** button and refuses
any start, for a firmware that must not be installed, such as one that needs a roof-mounted RTK base updated too
(DumbyLuba#3). A read-only model no longer shows an **Update to X** button that the start refused anyway: "Not
offered: read-only model, update its firmware from the Mammotion app". See
[Mammotion account](docs/features/mammotion-account.md). Tests: `CloudRobotActionsTest`, `CloudViewModelTest`.

**Spiral from the centre now starts at the centre**: from the edge and from the centre gave the same route in the
preview: the same rings driven the other way, and with *Borders first* the outer border lap came first in both, so the
route started at the same place on the boundary. From the centre the border laps now come after the spirals, which grow
out to them: the zone starts with the zigzag of its centre and ends on its edge. Aire de jeux still falls back to the
edge (no safe order from the centre, warned in the preview) and Figuier is mowed in zigzag in both directions. See
[spiral direction](docs/features/mowing-preparation.md#spiral-direction). Tests: `SpiralDirectionTest`,
`SpiralCentreResumeTest`.

**Zamboni along uneven borders: Zamboni blocks setting**: uneven borders and no-go zones cut a zone into blocks, and
the blocks under 8 passes (2 m at 25 cm) kept the zigzag, so a zone with bumpy borders got little or no Zamboni (Enfer
on the reference map: none). The new **Zamboni blocks** choice in Task settings (Zamboni only) sets the smallest block
ordered: Large (default, unchanged), Medium too (6 passes at 25 cm) or All (4 passes); a block is still kept in its
Zamboni order only where it costs no more than its zigzag. Reference map: blocks in Zamboni order Enfer 0 / 4 / 7, Fosse
5 / 10 / 15, Piscine 6 / 7 / 11; mission −3.3 to +5.0 %. See [Zamboni blocks](docs/features/mowing-preparation.md#zamboni-blocks).
Tests: `ZamboniBlocksTest`, `MowingTaskSettingsTest`.

**Narrow passages mowed**: Potager was under-mowed: its two passages to the upper parts were never mowed, only crossed
with the blades stopped. The coverage area and the border laps are rounded at the 43 cm pivot radius, so a passage
under about 1.5 m between two parts of a zone was left out, and not even counted as missing. Each such neck of a zone
on a recorded boundary now gets passes along it (rows crossing it in one straight line, chassis inside the zone with
the lap margin, one spacing apart at most), extended into the wide parts up to where the robot can pivot, in every
mowing mode, and the passage counts in the coverage. Reference map: only Potager changes, unmowed area 1.85 → 0.65 m²,
mission +3 to +6 %. Sharp corners and bent passages stay unmowed. See [narrow passages](docs/features/mowing-preparation.md#narrow-passages).
Tests: `NarrowPassagesTest`, `NarrowPassageReferenceTest`.

**Zamboni U-turns follow slanted borders**: along a border that is not square to the passes, Zamboni (especially with
Zamboni blocks All) kept pivoting, because a rolling U-turn had to stay inside the area of the passes, half a cut inside
the border lap, and did not fit there without leaving the corner unmowed. A rolling U-turn may now follow the border
into the band of the border lap, its chassis at the outer margin from the recorded boundary and the no-go zones, as the
lap itself. Where this would leave a zone without a safe link between its blocks, the route is computed without the
oblique U-turns. Measured at 25 cm: a side slanted 40°, 15 → 27 of 27 U-turns without pivot; reference map with Zamboni
blocks All, 178 of 300 → 216 of 312 U-turns without pivot, degrees pivoted −17 %, same mission duration and coverage;
default blocks, pivots ×0.59 → ×0.53 of Zigzag. Piscine now takes 59° instead of 75° (mission +1.4 %, mowed part less
continuous after a stop). Acute corners slanted more than about 40° still pivot. See
[U-turns along the border](docs/features/mowing-preparation.md#zamboni-experimental). Tests: `ZamboniSlantedBorderTest`,
`ZamboniDeadEndTest`.

**Lighter publication checks**: a `tools/check.sh` run that passes the planner sweeps records the sources they ran on
(`tools/planner-sweeps.sh`, version number left out), so the publication no longer runs them a second time on the same
sources; the publication runs its tests on 2 processes instead of 4 and reuses the gateway firmware files of the
previous release when the firmware did not change.

Version 1.20.0 (190): **Robot tab redesign, cumulative real coverage, security audit fixes, community PRs #6–#10, and codebase modularization**. Aliyun cloud quota handling, quieter UI and startup intro, guaranteed STOP paths, slip run-up retry, map sync STOP handling, camera keep-alive fix, map headlamp switch, camera window left edge, stale lift filter and optional brief-lift resume, Pause button on the mowing bar, `MapRouteCanvas` static caching, and ESP32 gateway firmware `gateway-0.6.1` (hardened `/wifi` and OTA proofs, post-code admission, BluFi sequence recovery, modular split).

**Older Aliyun cloud within its quota**: on a LUBA 1 (DumbyLuba#3, 2026-11-03) the cloud map stayed at "0/8 elements
read" and every attempt, even a short account reading, ended on "Aliyun cloud: too many requests, next try in 60 s".
Robots on that cloud (firmware before 1.30.25.1) have a send quota, which the app used up: two keep-alive commands every
15 s during a reading, a map element still arriving asked again (the robot started it over from its first frame, the
time spent waiting for a command's turn being counted as the robot's silence), and a retry every minute after a 429.
The app now follows PyMammotion's rules: 600 commands at most in 12 h, and after a 429 no cloud command for 12 h, never
retried sooner, both kept when the app restarts; the action ends at once on the reason ("Aliyun cloud: too many
requests, cloud commands paused for 11 h 58 min…" or "command budget used up (600 in 12 h), next command in…"). No
keep-alive during an Aliyun reading, the Account screen reads an Aliyun robot again only 30 min after its last account
reading (the panel still reads it on request), and the map element timeouts count only the wait for the robot. Checked
against a simulated cloud only. See [Mammotion account](docs/features/mammotion-account.md#older-aliyun-cloud). Tests:
`AliyunRateLimitTest`, `AliyunCloudTest`, `ReadingClockTest`, `CloudViewModelTest`.

**Robot tab**: the Device tab is now called **Robot**, and its screen is laid out again. On the Fold cover screen, the
charging card pushed the map card and its **Start mowing** button below the screen. The battery line and the charging
card make way for one compact vitals card, the same height charging or not: battery with its bar, the threshold that
applies marked on it ("Return at 20 %", "Resume at 90 %"), and the RTK position. The robot photo shrinks, down to
120 dp, so that the vitals and the map card stay in view without scrolling on a short screen; a tall phone keeps the
full photo. On the Fold unfolded in landscape (from 600 dp wide, wider than tall), the robot sits on the left and its
vitals and map on the right, centred in the page; unfolded in portrait, the single column stays, the large photo above
the vitals and the map (two narrow columns stuck to the top left half of the screen empty). The map reading links move
into the map card. See [interface](docs/features/interface.md#robot-home). Tests: `HomeScreenLayoutTest`; screenshots
`home-fold-cover-charging`, `home-fold-unfolded`, `home-fold-unfolded-portrait` (`UiShotsAccueilTest`).

**Real coverage adds up the mowings**: the Real coverage layer of the map showed only the latest mowing, so a mowing
interrupted then started again, a zone mowed the next day or a finishing pass replaced what the earlier mowings had
mowed (a finishing pass, targeting temporary zones, even showed everything else as gaps). The layer now adds up the
mowings of each zone until a mowing goes to the end of its route there, after which the next mowing of that zone starts
afresh; zones not mowed yet are left out, and "Covered x %" in the mowing bar counts the earlier mowings of the cycle.
At launch the layer is rebuilt from the recorded tracks. The task detail still shows the coverage of that mowing alone.
See [map → real coverage layer](docs/features/map.md#real-coverage-layer). Tests: `CumulativeCoverageTest`.

**Quieter interface**: green, the brand colour, now marks only what matters. Section titles are in sentence case
("Route mode", "My map") instead of spaced capitals; the map action bar keeps green for Mow alone, Manual, History and
Map turning neutral instead of blue, orange and purple; setting values (cutting height, speed, margin…) are in the text
colour instead of blue next to the green sliders; a ticked check row no longer turns green, the tick shows the state;
the Optimized route tile loses its sparkle. STOP and EMERGENCY STOP keep their capitals. Layout, wording and features
are unchanged. See [interface inspired by the Mammotion app](docs/UI_MAMMOTION.md#quieter-chrome-2026-11-03). Tests:
`GatewayPanelTest`, `HistoryComposeTest`; screenshots refreshed.

**New startup intro and a refinement pass**: the intro after the splash screen now picks up exactly where the system
splash leaves the mascot, same size and place, so the hand-over no longer jumps. The mascot rises, the name and "Your
garden, simply." come in under it, and a mower pass stripes the lawn across the bottom of the screen, about 1.3 s in
all; a tap anywhere still skips it, and the "Tap to continue" prompt is gone since the intro never waits. Across the
screens: on a tall phone the Robot tab keeps the vitals and the map card at the bottom, within thumb reach, with the
robot centred above them instead of an empty band at the bottom; the route preview figures and the setup assistant
choices are on neutral tiles instead of pale green ones; every setting row starts with the same neutral icon tile;
group titles sit closer to their own card; small titles lose their negative letter spacing; the mowing replay uses the
app's slider. See [identity](docs/BRANDING.md) and [interface](docs/UI_MAMMOTION.md#refinement-pass-and-new-intro-2026-11-04).
Tests: `DumbyIntroTest`, `HomeScreenLayoutTest`; screenshots refreshed.

**STOP always written** (audit of 2026-11-05): several paths could leave the robot without its zero-speed STOP.
After a Bluetooth write that failed, was refused or timed out, the STOP queued by the failure waited behind the failed
write until the link was closed, so it was never sent; it is now tried right away, and a refused frame gives its
sequence number to the next one so the robot does not drop the frames that follow. An activity purging its own
commands could also drop a STOP still waiting to be written, after which every stop of that connection did nothing;
the stop sequence now survives purges, a motion setpoint sent while it waits is refused, and a STOP that was lost is
queued again. A stop that keeps the link open (robot error, lift) now ends the frontal border test and the
collision-lock back-off, which went on driving behind it. A STOP pressed while a route waited for a robot protection
to clear no longer leaves the link stuck in "Closing" without a STOP. The global STOP cancels the automatic resumes
still waiting (gateway update, recharge with the gateway lost, rain return), which could restart the mowing after a
reconnection. On the map, the global STOP bar and the screen kept on now also cover the frontal border test, the
command cutoff test, the back-offs, the Mammotion return and the cutting height sequence; the frontal border test
stops when the app goes to the background. See [safety](docs/features/safety.md#global-stop) and
[interface](docs/features/interface.md#global-stop-bar). Tests: `StopSequenceTest`, `RobotBleStopPathTest`,
`BorderFrontalBenchTest`, `RobotBleDockResumeTest`, `RobotShellUiTest`, `ProtocolTest`.

**ESP32 gateway: Wi-Fi page and updates hardened** (audit of 2026-11-05): saving a network on `/wifi` restarted the
board at once, without authentication and even while the Fold piloted the robot or the gateway followed a route on its
own, so any device of the Wi-Fi (or a web page opened on a phone) could cut the robot link without a safety stop. The
page is now refused while a pilot is connected or a route is followed (its network scan also blocked the board for
seconds), and saving needs the board's access point or the 3 min pairing window opened by its button. Wrong code proofs
of an update are limited like the pilot's connection (5 per minute) instead of letting the six-digit code be tried in
a loop, and are no longer written to the board's flash at each try. An autonomous tracking started by the Fold during
the 3 s announcement of an update now makes the gateway give up the update instead of restarting in the middle of the
route. See [ESP32 gateway](firmware/esp32-gateway/README.md#web-pages). Tests: native `test_core`
(`test_ota_proof_gate_limits_wrong_codes`, `test_wifi_page_refusal`).

**STOP within reach on every screen, and safer resumes** (audit of 2026-11-05): **Resume** on an interrupted move to a
point drove the robot again at once, without the supervision box, without the box of the section beyond the map and
without drawing the path; it now reopens the Move to a point panel on the same destination, both boxes to tick again.
The Charging station dialog stayed open over the STOP bar while its route drove the robot: it closes when the route
starts, and every dialog (and the full-screen task detail) shows its own STOP while the robot may move. Folding the
Fold, rotating or changing the language no longer reopens the notifications of a notification tapped earlier, nor
sends the screen back to the page of the setup assistant, which stopped a running test. Explore without a robot shows
the demo garden once instead of at every opening of the map. After two refused permission requests, Allow
notifications opens the Android settings instead of doing nothing. An outline the robot map holds but JTS rejects
(crossing itself, zero area) no longer crashes the Robot tab at every launch: the area is repaired or left out. The
back-off of a route exit checks the reverse itself, never through a no-go zone or an obstacle to reach a clear pose
behind it. See [station and moves](docs/features/station-and-moves.md), [interface](docs/features/interface.md#global-stop-bar)
and [real mowing](docs/features/real-mowing.md#leaving-the-trajectory-back-off-and-resume). Tests: `MapPointResumeTest`,
`DialogStopTest`, `MainActivityLaunchRequestTest`, `CoveragePlannerTest`, `DriftRecoveryTest`.


**Firmware update only from a known idle robot** (audit of 2026-11-05): Update to X was refused only for a list of
busy states, so an unknown state (account report not received yet), a state read long ago or a state where the robot
drives while recording a map let the update start. It now needs a robot ready or charging, read less than 2 min ago,
and the version check of the previously chosen robot is no longer kept when another robot is chosen. See
[Mammotion account](docs/features/mammotion-account.md). Tests: `CloudRobotActionsTest`.

**Joystick refused during a back-off** (audit of 2026-11-05): the joystick was accepted while the "Unblock" back-off
or the collision-lock back-off drove the robot, their setpoints interleaving; it is now refused until the back-off
ends, like during a mission or a test. See [manual control](docs/features/manual-control.md#guards). Tests:
`RobotBleManuelTest`.

**UI/UX pass over every screen**: quieter text and controls, and fewer dead ends. Body and label text no longer spreads
its letters apart (Material's 0.25 to 0.5 sp tracking replaced by 0.1 sp). The chosen option of a segmented control
(appearance, language, zone choice, route options, replay speed…) is a raised light thumb instead of a black pill that
competed with the page's main button, and TalkBack reads which option is chosen. On the Robot tab the battery and RTK
figures line up, and without a map the map card's main button reads the robot map, or connects the robot, instead of
offering a mowing that could not start. Me aligns its account, appearance and language rows with the others; Service
says why entries are greyed without a robot; the Map sheet says when the local corrections are available. "Joystick
ready" no longer contradicts the locked joysticks, times shown to people lose their milliseconds, and durations,
percentages and the zone order no longer leave a lone "%" or zone name at the start of a wrapped line. See
[interface](docs/UI_MAMMOTION.md#uiux-pass-2026-11-06). Tests: `HomeMapActionTest`, `JoystickPanelStatusTest`,
`FormatClockTest`; screenshots refreshed.

**Wheels slipping: run-up retry before an estimated obstacle**: on 2026-11-08 at 17:58 the robot slowed from 25 to
1 cm/s within 4 s, wheels slipping on a slope, and stopped on "Presumed blockage: no translation for 3 s". The app placed
an estimated obstacle 54 cm in front of it; with that obstacle neither the bypass nor the deferral of the segment found
a route, and the mowing stopped at 46 % although nothing had been hit. The first stall at a place now backs off at
least 30 cm along the trail, blades OFF, and drives the same route again with a run-up ("Back-off of 30 cm for a
run-up"); only a second stall within 1.5 m of the same place, after 6 run-ups in the mission, or when no back-off is
possible takes the obstacle path as before. Same rule on the Fold, through the gateway and in the obstacle simulation.
Log event `route_stall_retry`. See [obstacles](docs/features/obstacles.md) and
[obstacle bypass](docs/OBSTACLE_BYPASS.md). Tests: `StallRetryTest`, `RobotBleBlockageTest`, `DisturbanceBenchTest`.

**Map sync and the global STOP** (audit of 2026-11-05, item 1): the global STOP closed the link before the sync
abandoned its recording, so the record cancel was refused and the robot kept its element open in recording state; a
protection stop (lift, robot error) kept the link and the sync went on to its next outline, then ended on "move
refused" instead of the stop; and the global STOP bar disappeared from the map between two drives of the sync. The
link now ends the sync itself on any stop, writes the record cancel in its stop sequence before the zero-speed STOP,
and the STOP bar stays for the whole sync, labelled "Sync with the Mammotion app", screen kept on. The robot side of
the sync moved out of `RobotBle.kt` (`ble/MapSyncLink.kt`). See [map sync](docs/features/map-sync.md) and
[interface](docs/features/interface.md#global-stop-bar). Tests: `MapSyncBenchTest`, `MapSyncRunnerTest`,
`RobotShellUiTest`.

**Android gateway: no BluFi sequence gap after a refused write** (audit of 2026-11-05, item 3): a frame the Redmi's
Bluetooth stack refused, or threw at, kept its sequence number although it never left, and the robot drops every frame
after a gap, the gateway's safety STOP included. Its number now goes to the next frame, as on the pilot's own link
since the audit. A write the robot answers with an error is left as it is: whether the robot took that frame is not
known (the ESP32 gateway cannot tell either; see the audit of 2026-11-11). See
[Android gateway](docs/ANDROID_GATEWAY.md). Tests: `GatewayTest`.

**Sign-out ends a tracking through the account** (audit of 2026-11-05, item 8): signing out during a native return or a
firmware update tracked through the Mammotion account left the tracking running with the old session; it showed itself
active again and refused every sign-in for its 10 to 30 min. Sign-out now ends it (the return or the update goes on on
the robot). See [Mammotion account](docs/features/mammotion-account.md). Tests: `CloudViewModelTest`.

**Redmi gateway: the pilot place only after the code** (audit of 2026-11-05, item 2): the pilot place was reserved as
soon as a host connected, before the code was proved, and wrong codes were counted for the whole gateway; any host of
the home network could keep the pilot, and its STOP, out by connecting again and again without the code, or lock it
out for a minute with five wrong codes. The place now goes to the first pilot that proves the code, at most 4
handshakes run at a time (one per address), and wrong codes are counted per address. A refused pilot sees "Gateway busy
with another pilot" and retries. The ESP32 gateway is unchanged for now. See [gateway](docs/features/gateway.md) and
[Android gateway](docs/ANDROID_GATEWAY.md). Tests: `GatewayTest`.

**Report: observed runtime and recharge keep their unit**: the "min" of the observed runtime and of the recharge time
in a mowing report could start a wrapped line, unlike the other durations since the UI/UX pass (no-break space).
Tests: `TaskHistoryTextTest`.

**Code quality and maintainability pass (2026-12-17)**: `BladeController` keeps queued `StopSequence` frames when
purging before blades OFF, `CloudViewModel` and `DockExitRunner` rethrow `CancellationException` before catching errors,
all 7 `Thread.sleep` waits in `gateway/` are replaced by latches, conditions, and scheduled close callbacks, and
deprecated Robolectric `withIntent` service test calls are replaced by direct `onStartCommand`. Structurally,
`RobotBle` delegates message dispatch (`RobotMessageDispatcher`), shared IO/stores (`RobotPersistence`), and command
queuing (`RobotCommandQueue`), dropping below 800 non-import lines and emptying `LARGE_FILES`; large classes in
`auth/`, `ble/`, `autonomy/`, `gateway/`, and `ui/` are split (`CloudActionTrackers`, `CloudCameraController`,
`RouteStartValidator`, `RouteResumeScheduler`, `RemoteLegRunner`, `MapNavRange`, `GatewayRobotAutonomy`,
`ObstacleListPanel`, `ObstacleSimPanel`), and all non-planner lines over 180 characters are wrapped (`LONG_LINES` down
from 165 files / 1252 lines to 56 untouched planner/map/simulation/obstacles files / 293 lines). See
[audit of 2026-12-17](docs/AUDIT_2026-12-17.md) and [code guidelines](docs/CODE_GUIDELINES.md). Tests:
`RobotBleStopPathTest`, `CloudViewModelTest`, `CodeGuardrailsTest`, `BilingualTextGuardTest`, `GatewayServiceTest`,
`RelayServicesTest`.

**Camera commands no longer stop mowing through the gateway** (GitHub PR #6): starting a mowing with the camera page
or its thumbnail open sent `CAMERA_VIDEO_ON` (`vi_switch=1`) through the gateway; its Wi-Fi round trip could exceed the
1.5 s kept for setpoints, STOP and blades and stop mowing at 0 % with a GATT timeout. Camera commands (`vi_switch`,
`refresh_fpv`) move nothing: through the gateway they now share the 5 s keep-alive timeout and are dropped if lost in a
Wi-Fi outage, while a direct Bluetooth link keeps the strict 1.5 s. See [camera](docs/features/camera.md). Tests:
`KeepaliveLossTest`.

**Headlamp button on the map** (GitHub PR #7): a headlamp switch in the map's right side bar (under the layers button)
switches the robot's headlamp over the robot link (Bluetooth or gateway, local mode included), turns green once the
robot reports it on and reads the state when the map opens (`set_car_manual_light` ids 1125/1127, `lamp_power_ctrl` 2,
and `get_car_light(1126)`). The read-only policy accepts only this manual on/off switch (no automatic night mode, no
brightness), and headlamp writes share the gateway keep-alive timeout so they never stop a mission. Always enabled for
models with a headlamp (Yuka family, or any robot that has already answered a headlamp read) and once the link is ready
on other models; off on the demo map. See [map](docs/features/map.md). Tests: `HeadlampTest`,
`NavReceiverAcceptanceTest`.

**Map camera window reaches the left edge** (GitHub PR #8): once enlarged, the camera window on the map stopped about
56 dp short of the left edge because its original margins squeezed the drawn window while its bounds used its full
width. The window is now measured at its own width and overflows those margins on the side opposite its anchor corner,
so it can be moved and enlarged up to every edge of the screen. See [camera](docs/features/camera.md).

**Stale lifts ignored and optional resume after a brief lift** (GitHub PR #9): lift or tilt errors dated by the robot
before tracking started while the robot does not report itself lifted (`self_check != 14`) are logged (`lift_stale`)
and ignored on both the pilot and the gateway (`RobotObserver`). A new opt-in switch, Smart features → **Resume after
a brief lift** (off by default), resumes mowing once the robot is level and still for 10 s (within 2 min), deferring
the lifted segment to the end of the mowing like a blockage (and giving it up if lifted again while retrying it), up to
5 times per mowing and never twice at the same place before moving away; STOP (app or robot button), Pause and
disconnection cancel it, and a refused or failed resume raises an alert. See [safety](docs/features/safety.md) and
[mowing preparation](docs/features/mowing-preparation.md). Tests: `LiftResumeTest`, `RobotBleLiftResumeTest`.

**Pause button on the mowing bar** (GitHub PR #10): the mowing bar now has a **Pause** button next to **STOP**. Pause
stops the robot and blades with the same stop sequence, without an alarm, while keeping the robot link up and the
progress saved so the resume panel ("Paused") continues the mowing where it stopped; **STOP** remains the full safety
stop that closes the link. See [real mowing](docs/features/real-mowing.md). Tests: `InterruptionSummaryTest`,
`RobotBleStopPathTest`.

**Code quality and maintainability follow-up (2026-12-17)**:
- Split the remaining 6 long functions (`CoveragePlanner.plan`, `AutomaticPlanner.plan`, `LocalMowingOrder.schedule`,
  `MapCorrectionEditor`, `BorderTypeEditor`, and `MapScreenContent` across `MapRouteController.kt` / `MapScreen.kt`),
  emptying `CodeGuardrailsTest.LONG_FUNCTIONS`.
- Cached `MapRouteCanvas`'s static layer (`MapGridLayer`, `MapStaticLayer` using `Picture` + `drawWithCache` +
  `StaticDrawHookRef`, `MapDynamicLayer`) across 5 Hz telemetry updates and pans while breaking trail segments on
  `MissionTrail.isBreak` in `LiveGeometry.build`, and fixed `idleManualStatus` after runtime language switches.
- Eliminated the remaining 3 Kotlin compiler warnings (`WirelessDebugKeeper`, `SweepBarProbeTest`), lowered
  `INLINE_LIBRARY_NAMES` from 4 to 2, and wrapped all remaining > 180-char lines across `planning/`, `obstacles/`,
  `simulation/`, and `map/` (extracting `MowingPreviewPage` and `MowingPreviewDetails` in `MowingTaskPages.kt`),
  emptying `CodeGuardrailsTest.LONG_LINES`.
- Split `firmware/esp32-gateway/src/robot.cpp` into `robot_internal.h`, `robot.cpp`, `robot_ble.cpp`, and
  `robot_autonomy.cpp`, and `main.cpp` into `gateway_internal.h`, `web_pages.h`/`web_pages.cpp`, `console_cmd.h`/
  `console_cmd.cpp`, and `main.cpp`.
- See [audit of 2026-12-17](docs/AUDIT_2026-12-17.md), [audit of 2026-11-11](docs/AUDIT_2026-11-11.md), and
  [code guidelines](docs/CODE_GUIDELINES.md). Tests: `JoystickPanelStatusTest`, `WirelessDebugKeeperTest`,
  `SweepBarProbeTest`, `MapRouteCanvasCacheTest`, `LiveGeometryTest`, `CodeGuardrailsTest`, `BilingualTextGuardTest`,
  PlatformIO `native` (249 cases), `s3lipo`, and `tcall`.

Version 1.21.0 (191): **Sweep mowing mode, immutable RobotProfile for Yuka mini, gateway Wi-Fi resilience, partial mowing range, and quieter notifications** (community PRs #11 & #12). Gateway Wi-Fi roaming relisten/locks/journal, upload resend and BLE queue stall resume, pilot clock offset, docking retry, progressive turn ramp and spin-stall retry, MowRange partial mowing and per-area remembered settings, OutageAlertSettings and retry-held notifications, SelfCheck.STATION_MOVED, DockedHeading, front-caster drift back-off, immutable RobotProfile for Yuka mini (motion still locked) with per-model transit autonomy factor (1.5x LUBA 2 AWD / 4.0x Yuka mini) and dynamic gateway ReturnCost, and Sweep route mode (Racetrack, SpiralLoops, RollingLink, SweepJoins) with faithful preview of skipped/shortened passes; ESP32 gateway firmware unchanged (gateway-0.6.1).

**Gateway resilience and docking retry (GitHub PR #11, lot 1)**:
- **Wi-Fi roaming, locks and gateway Wi-Fi journal**: `GatewayService` watches Wi-Fi networks (`GatewayRelisten`) and
  reopens its listener and mDNS announcement after a network/address change or repeated accept failures, keeps its
  Wi-Fi and multicast locks held while running, and writes a capped journal (`gateway-log.jsonl`, rotated to
  `gateway-log.1.jsonl`, 2 MB each) with `GatewayWifiWatch` samples (IPv4, RSSI, channel/frequency, screen, Doze,
  listener, pilot and router reachability probes every 10 s). Does not read access point BSSID and adds no background
  location permission. Tests: `GatewayRelistenTest`, `GatewayWifiWatchTest`, `GatewayServiceTest`.
- **Upload cut by Wi-Fi resent immediately**: on gateway reconnection (`RemoteLegs.linkResumed`), any route or guard
  upload still waiting for its receipt fails at once with `UploadCut` instead of waiting 60 s and is resent on the new
  connection (`gateway_upload_resend`, up to 3 times). Tests: `RemoteLegsUploadTest`.
- **Resume after congested gateway BLE queue**: when the gateway stops tracking on write-queue saturation or an
  unconfirmed write with the robot stop confirmed (`LinkStall`), the pilot pauses 5 s for the queue to drain and resumes
  from the real pose (`route_link_stall_recovery`, up to 8 times per mission). Closed links and refused writes still
  stop the mission. Tests: `LinkStallTest`.
- **Pilot clock propagated to the phone gateway**: pilot pings carry the pilot's wall clock (8-byte payload, ignored by
  older gateways and the ESP32); the phone gateway stamps commands with it (`PilotClock`, `Clock.commandNow`, fastest
  ping in the last 10 s, ignoring offsets beyond ±10 min, reset on clock jumps and disconnect). Tests: `PilotClockTest`.
- **Docking retry after -1203 ("Recharge has failed")**: the official Mammotion return is retried up to 3 times, 3 s
  apart, while the robot remains within 1 m of the approach point (`NativeDocking.retry`; timeouts are not retried),
  and `-1203` errors during docking or dated before the route started no longer stop the mission
  (`recharge_error_handled`). Tests: `NativeDockingTest`.

**UX, safety, mowing range, and notification improvements (GitHub PRs #11 & #12, lot 2)**:
- **Charging station moved (self-check 29)**: `SelfCheck.STATION_MOVED` explains the condition and the protection
  panel shows **Charging station moved** with guidance to re-set the station position in the Mammotion app.
  Tests: `RobotErrorCatalogTest`.
- **Docked robot heading**: while charging within 40 cm of a base with a known entry axis, the map draws the robot
  along the exit line (`DockedHeading`) instead of a stored pose. Tests: `DockedHeadingTest`.
- **Back-off before turning for front-caster models**: `DriftRecovery.plan(..., backOffFirst)` prefers backing off at
  least 30 cm along the trail before pivoting on front-caster models (`ModelSupport.casterFront`).
  Tests: `DriftRecoveryTest`.
- **Progressive turn start and pivot stall detection**: pure pivots ramp angular speed from 150 over 800 ms
  (`TurnStart.limit`) and stop/retry twice when heading moves less than 10° in 3 s before reporting a blocked turn
  (`PivotStall`, handled as a blockage on both local tracking and gateway legs).
  Tests: `TurnStartTest`, `LegRunnerTest`, `SmartResumeTest`.
- **Headlamp full brightness**: turning the headlamp on now also sets `lamp_ctrl = power_on`,
  `ctrl_lamp_bright = true`, and `lamp_bright = 255` (`Commands.manualHeadlamp` in `ReadOnlyPolicy`), keeping the
  existing map button and gateway keep-alive handling. Tests: `HeadlampTest`.
- **Partial mowing range and per-area remembered settings**: `MowRange` limits a new mowing to a percentage range of
  the cutting distance (session-only, excluded from duration estimates, shown greyed with Start/Stop % markers in
  `MapLive` and `MapRouteCanvas`'s dynamic layer without invalidating `MapStaticLayer` caching). `MowingTaskStore`
  remembers task settings per selected zone set while sharing battery thresholds.
  Tests: `MowRangeTest`, `RangePreviewTest`, `MowingTaskAreaTest`, `MapRouteCanvasCacheTest`.
- **Quieter notifications with immediate off-map alerts**: `OutageAlertSettings` adds a toggle for prolonged outage
  notifications; `LocalNotifications.resolve` cancels resolved outage notifications and orphaned summaries instead of
  posting **Link restored**; `RobotAlertCenter.holdDuringRetries` (using `Clock.elapsed()`) holds recoverable alerts
  for 20 s (+ pending retries up to 3 min) while keeping `AlertKind.OFF_MAP` immediate.
  Tests: `LocalNotificationsTest`, `RobotAlertHoldTest`, `RobotBleDiversTest`.

**Immutable `RobotProfile` for Yuka mini and calibrated return model (GitHub PRs #11 & #12, lot 3a)**:
- **Immutable `RobotProfile` instead of shared mutable globals**: adds `RobotModel.YUKA_MINI` with an original
  illustration (`robot_illustration_yuka_mini.xml`), top-down map drawing (`drawYukaMini`), and `RobotProfile`
  (413 × 670 mm padded envelope, `frontM = 0.41`, 19 cm cut width, 12 cm default / 13 cm max spacing,
  `fixedCutHeight = true`, `casterFront = true`, 1.5× stateless `TrackingTolerance`). Threaded explicitly through
  planning, `PointPlanner` (cache keyed on both shapes and robot envelope), autonomy (`LegSpec.fixedHeight` flag 64),
  BLE runners, gateway, map, and UI; fixed cutting height controls are hidden on manual-knob models. Motion stays
  locked in `ModelSupport.VALIDATED_PREFIXES` until validated.
  Tests: `RobotProfileTest`, `TrackingToleranceTest`, `RobotModelTest`, `LegRunnerTest`.
- **Calibrated transit return model and dynamic gateway `ReturnCost`**: prices blades-OFF return drives with
  `RETURN_TIME_FACTOR = 1.0` and a per-model `RobotProfile.transitAutonomyFactor` (conservative `1.5×` default for 4WD
  LUBA 2 AWD until field-measured, `4.0×` for Yuka mini from field measurements), wired into `ReturnCost.of(...)` and
  `RouteMission.returnCost()` and sent as an optional trailing field on `LegSpec` so the gateway re-evaluates the
  return threshold from the robot's live position.
  Tests: `ReturnReserveTest`, `RobotProfileTest`, `LegRunnerTest`.
- **Docking approach tolerance widened to 40 cm**: `OrphanDock.APPROACH_M` (reused by
  `RobotBle.NATIVE_HANDOFF_APPROACH_M`) increases from 20 cm to 40 cm so a final pivot slide does not refuse official
  Mammotion docking, which plans its own path to the base. Tests: `OrphanDockTest`.

**Sweep mowing mode (GitHub PR #11, lot 3b)**:
- **Sweep route mode with racetrack passes, spiral outer loops, and Dubins rolling links**: appends
  `CoverageMode.SWEEP` and `TurnStyle.SWEEP` (mapped onto `LINES` with `TurnStyle.SWEEP`), adds Warnsdorff `Racetrack`
  pass ordering, `SpiralLoops` outer loop chaining (validated against border and obstacle constraints), `PivotCount`
  orientation scoring, `RollingLink` Dubins curves across radii 0.8 / 0.6 / 0.45 / 0.35 m, and `SweepJoins` link
  reordering/trimming; keeps `TurnStyle.LAWN` locked on for Sweep and raises perimeter loops up to 10 (defaulting to 8
  when Sweep is picked; no-go loops stay capped at 4).
- **Faithful Sweep preview**: records every skipped or trimmed pass piece in `SweepJoins.Result.omittedPaths`, greys
  them out in `MowingPreview` and `MapRouteCanvas`'s dynamic layer (over the white center line), updates the default
  Start marker and `fxRoute` to the adjusted paths, and shows skipped/shortened metres and fallback pivot link counts.
  Tests: `SweepPatternTest`, `RollingLinkTest`, `SweepJoinsTest`, `MowingTaskSettingsTest`.

Version 1.22.0 (192): **Yuka mini (`Yuka-MN`) unlocked after model trial validation and locale-independent refusal formatting** (DumbyLuba#4, DumbyLuba#15); ESP32 gateway firmware unchanged (gateway-0.6.1).
- Adds `Yuka-MN` to `ModelSupport.VALIDATED_PREFIXES` based on the DumbyLuba#4 diagnostic archive (`YUKA mini 600` /
  `HM020080YKMINI06`, firmware `1.30.37.5`): command cutoff (`ROBOT_STOPPED`, self-stop ≤ 1.08 s, 7 cm drift),
  low-speed joystick (41 sequences, 48 m driven), supervised blade test (`ON_AND_OFF_REPORTED`, up to 3119 RPM, OFF
  verified before and after), BLE map read (`25/25` via `DEV_NAVIGATION`), Wi-Fi camera (`640×480`), and GATT STOP.
- Adds a defense-in-depth fixed cutting height guard in `BladeController.setBladeHeight` and
  `BladeController.startHeightSequence` refusing motorized height commands on manual-knob models (`fixedCutHeight`).
- Updates validated-model guard labels and refusal messages in `ModelSupport`, `MapSyncLink`, `ManualDrive`,
  `BladeSafety`, `NavTest`, and `TeachSafety` (plus `RobotScanner` and `RobotModel` comments), docs
  (`supported-models.md`, `safety.md`, `bluetooth-connection.md`, `README.md`), and tests.
- Known caveats documented: departing while actively charging (~89–94%) still awaits a reworked `PileLeave` fallback
  (100% or off charging contacts works normally), and the ESP32 gateway firmware still lists `Luba…` prefixes only
  (direct Bluetooth or Android gateway for Yuka mini).
- Tests: `ReadOnlyPolicyTest`, `ModelTrialTest`, `RobotProfileTest`, `GatewayAutonomyTest`,
  `CloudRobotFilterAcceptanceTest`, `RobotBleHoldHeightTest`, `BladeBenchTest`, `BladeTest`, `NavRandomTest`,
  `TeachTest`, `CodeGuardrailsTest`, `BilingualTextGuardTest`.
- **Locale-independent formatting in border/detour refusals**: `EdgeContact.longLink` and
  `ObstacleBypass.detourRefusal` now format numbers with `I18n.locale` instead of the JVM default locale, fixing
  `EdgeContactAcceptanceTest` failures on non-French hosts (reported in DumbyLuba#15) and matching the in-app
  language choice on devices with a different system locale.

Unreleased:

**Station exit falls back on the firmware leave-dock while the robot charges**. On its station and charging (about
89–94 %), a Yuka mini ignored the gateway's station exit commands ("Station exit stuck"); fully charged or off the
contacts the same exit drove off. After 3 s without the robot starting to move, still on its charging contact and with a
nominal self-check, the gateway's station exit (`LegRunner.exitDock`) now sends the firmware's one-touch leave-dock once
(`PileLeave`), only through an explicit `ExternalNavigationPolicy` allowance (`leavePile = true`, which opens neither
mowing, nor the native return, nor any other native action). It writes nothing while the firmware drives the robot off
(20 s and 1.5 m at most). Once the robot is off the contact and still, the straight exit is not carried on, since the
firmware can leave the robot turned (about 90° in the field): within 20 cm of the link point the route starts from there,
otherwise the usual tracking turns the robot and brings it to the link point, bumper watched (`dock_leave_pile` events).
The robot state check now runs after this step, since the firmware reports its own states while leaving. Tests:
`PileLeaveTest`, `DockLeaveHandoverTest`, `ExternalNavigationPolicyTest`.
