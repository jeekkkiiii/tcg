# Corner markers, USB camera, sharper frames — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Anchor the play area to four printed ArUco markers that are re-found every frame, let the user pick the tablet camera or a USB webcam (in setup and mid-game), and analyse sharper frames.

**Architecture:**
- **Core** gains a marker layout on `TableSetup` and the four marker bit patterns (pure Kotlin, so the server can draw the print page without OpenCV).
- **Vision** gains:
  - `MarkerFinder`: an OpenCV ArUco wrapper.
  - `MarkerCalibration`: setup-time measurement in mm.
  - `PoseTracker`: per-frame 4/3/held/lost logic.
  - A `CardDetector` that warps with per-frame corners at a warp size pinned at setup.
- **The app** wires the pose into `DetectionLoop` and the overlay, and adds camera selection, resolution/fps choice, focus/exposure lock and the setup flow.

**Tech Stack:** As before: Kotlin, OpenCV `org.opencv.objdetect.ArucoDetector` (present in openpnp 4.9.0-0 and opencv 4.12.0), CameraX 1.7.0, Compose, Ktor 3.6.2, plain JS.

**Spec:** `docs/superpowers/specs/2026-12-07-markers-and-usb-camera-design.md`

## Global Constraints

- Saved `setup.json` and `game.json` from the current release keep loading. Old setups are `anchor = TAPPED` and behave exactly as today.
- Markers: ArUco `DICT_4X4_50`, ids 0–3, 40 mm black square, with a white quiet zone of at least 10 mm when printed.
- Pose rules:
  - 4 markers seen: full homography.
  - Exactly 3 seen: affine update from those three, with no time limit.
  - Fewer than 3 for more than 5000 ms: show the banner "Can't see the corner markers" and pause detection.
  - The banner clears as soon as 3 or more markers are seen again.
- Warp size is pinned at setup to about 2 px/mm, with the long side capped at 2400 px.
- With the markers' ruler: expected card area is 63 × 88 mm ±35%.
- Both cameras are always available: a choice in setup, and a switch in the Log drawer mid-game.
  - In marker mode a switch keeps the setup.
  - In tapped mode a switch shows "Camera view changed — redo setup".
  - If the USB camera is unplugged mid-game, a banner offers "Switch to tablet camera". The app never switches silently.
- Resolution: the highest size up to 4032 px wide, any aspect. If it processes below 5 fps over the first 3 s, step down to 2560 px, then 1920 px, and remember the result per camera id.
- All existing tests stay green: `python3 -m unittest discover -s tools/tests && ./gradlew test :app:assembleDebug :app:lintDebug && node web-tests/phone.spec.mjs`.
- Packages are `com.gcgtracker.*`. No model identifiers, user names or emails anywhere.

## Review Focus

1. **Camera moved mid-game:** the same physical card keeps the same table coordinates, so the same id and stats. Pinned by `MarkerPipelineTest.cameraMoveKeepsTableCoordinates` (Task 2).
2. **A hand covers one marker, then two:**
   - One covered: tracking continues on the 3-marker affine estimate.
   - Two covered: the last pose is held.
   - After 5 s the banner shows and detection pauses; uncovering clears both.

   Pinned by `PoseTrackerTest.handOverMarkers` (Task 2).
3. **Markers placed badly at setup:** three markers, a duplicate id, or a crossed or non-convex layout are refused with "Place all four markers so they form a box around the play area". Pinned by `MarkerCalibrationTest.rejectsBadLayouts` (Task 2).
4. **Old tapped setup after upgrading:** it loads, keeps working pixel-pinned, and the image-size guard still applies. Pinned by `SetupCodecTest.oldTappedSetupLoads` (Task 1) and the existing DetectionLoop tests (Task 4).
5. **USB camera unplugged mid-game:** a banner with a one-tap switch, no crash and no silent switch. Pinned by `CameraChoiceLogicTest.unpluggedExternalOffersSwitch` (Task 4).

---

### Task 1: Core data model and marker patterns

**Files:**
- Modify: `core/src/main/kotlin/com/gcgtracker/core/track/Geometry.kt`
- Create: `core/src/main/kotlin/com/gcgtracker/core/track/MarkerPatterns.kt`
- Test: `core/src/test/kotlin/com/gcgtracker/core/track/TableSetupJsonTest.kt`, `app/src/test/java/com/gcgtracker/app/setup/SetupCodecTest.kt` (create if missing)

**Interfaces:**
- Produces:
  - `@Serializable enum class Anchor { TAPPED, MARKERS }`
  - `@Serializable data class MarkerLayout(val idTL: Int, val idTR: Int, val idBR: Int, val idBL: Int, val widthMm: Float, val heightMm: Float)` with `fun idsInOrder(): List<Int>` (TL, TR, BR, BL).
  - `TableSetup(..., val anchor: Anchor = Anchor.TAPPED, val markers: MarkerLayout? = null)`. The init check requires `markers != null` exactly when `anchor == MARKERS`.
  - `object MarkerPatterns { const val SIZE = 4; const val MARKER_MM = 40f; fun bits(id: Int): List<List<Boolean>> }`: the 4×4 inner bit grid (true = white) of ArUco DICT_4X4_50 for ids 0–3. A marker is these 4×4 cells inside a 1-cell black border, 6×6 cells in total. Throws for ids outside 0..3.

- [ ] **Step 1: Write the failing tests.**
  - `TableSetupJsonTest.missingAnchorDefaultsToTapped`
  - `TableSetupJsonTest.markersRoundTrip`
  - `TableSetupJsonTest.markersRequiredForMarkerAnchor` (constructing `anchor=MARKERS, markers=null` throws)
  - `SetupCodecTest.oldTappedSetupLoads`: a literal JSON from the current release (corners, zones, tableAspect, view, imageSize) decodes to TAPPED.
- [ ] **Step 2: Run them and watch them fail.** `./gradlew :core:test :app:testDebugUnitTest`. Expected: compile failure or FAIL.
- [ ] **Step 3: Implement.** For the bit patterns, generate ids 0–3 once with OpenCV in a scratch run (`Objdetect.getPredefinedDictionary(Objdetect.DICT_4X4_50)` + `generateImageMarker(id, 6, img, 1)`) and hardcode the results. Task 2 adds a test that checks them against OpenCV.
- [ ] **Step 4: Verify.** Same command. Everything passes.
- [ ] **Step 5: Commit.** `feat(core): marker anchor and ArUco patterns in table setup`

### Task 2: Vision — find markers, calibrate, track pose, detect with per-frame corners

**Files:**
- Create: `vision/src/main/kotlin/com/gcgtracker/vision/{MarkerFinder.kt,MarkerCalibration.kt,PoseTracker.kt}`
- Modify: `vision/src/main/kotlin/com/gcgtracker/vision/{Homography.kt,CardDetector.kt}`
- Test: `vision/src/test/kotlin/com/gcgtracker/vision/{MarkerFinderTest.kt,MarkerCalibrationTest.kt,PoseTrackerTest.kt,MarkerPipelineTest.kt}`. Extend `SyntheticTable` and/or `RealCardTable` with `markers: Boolean` (draw `MarkerPatterns` at the four play-area corners, outside the play area, inner corners exactly on the table corners, at 40 mm against a table height in mm passed in) and arbitrary image corners, so the camera can be "moved".

**Interfaces:**
- Consumes: `Anchor`, `MarkerLayout`, `MarkerPatterns` (Task 1).
- Produces:
  - `class MarkerFinder { fun find(gray: Mat): Map<Int, List<Pt>>; fun release() }`: ids 0–3 only, each mapped to its 4 image-px corners in ArUco order. Detects on a 0.5× downscale when the frame is wider than 2000 px, then refines corners at full resolution (`cornerSubPix` or ArUco refinement).
  - `object MarkerCalibration { fun calibrate(found: Map<Int, List<Pt>>): Result<Calibrated> }`, where `data class Calibrated(val layout: MarkerLayout, val innerCorners: List<Pt>, val tableAspect: Float)`. Corners are assigned by image position: top two by y, then by x; bottom two likewise. Each inner corner is the marker corner nearest the quad's centroid. widthMm and heightMm are means of opposite edges, measured with each endpoint marker's local px-per-mm (mean marker side px / 40). Failure message, verbatim: "Place all four markers so they form a box around the play area".
  - `enum class PoseStatus { FULL, PARTIAL, HELD, LOST }` and `data class Pose(val innerCorners: List<Pt>?, val status: PoseStatus)`.
  - `class PoseTracker(layout: MarkerLayout, initial: List<Pt>, lostAfterMs: Long = 5000) { fun update(found: Map<Int, List<Pt>>, nowMs: Long): Pose }`. 4 markers gives FULL. Exactly 3 gives PARTIAL: an affine transform from those markers' previous inner corners to their current ones (`Imgproc.getAffineTransform`), applied to the 4th. Fewer than 3 gives HELD with the last corners, or LOST once that has lasted more than lostAfterMs. A light EMA (α 0.5) smooths the corners, reset when any corner jumps more than 5% of the quad's diagonal.
  - `Homography`: add `constructor(corners: List<Pt>, tableAspect: Float, warpWidth: Int)` and `fun setCorners(corners: List<Pt>)`, which recomputes the matrices while keeping the warp size.
  - `CardDetector(setup, cfg, warpWidth: Int = 1600)`, plus `fun detect(frame: Mat, corners: List<Pt>): List<Detection>` (per-frame corners; the existing `detect(frame)` uses setup.corners). `DetectorConfig.expectedCardAreaFrac: Double? = null`: when set, it replaces min/maxAreaFrac with ±35% of it and seeds the typical-size history.
  - `fun markerWarpWidth(layout: MarkerLayout): Int` = `min(2400, round(2 × max(widthMm, heightMm)))` scaled so the long side is ≤ 2400; and `fun expectedCardAreaFrac(layout: MarkerLayout): Double` = (63 × 88) / (widthMm × heightMm).

- [ ] **Step 1: Write the failing tests.**
  - `MarkerFinderTest`: generated markers on a synthetic warped table are found with corners within 1.5 px; `MarkerPatterns.bits` matches OpenCV's generated markers for ids 0–3.
  - `MarkerCalibrationTest`: with a 600 × 375 mm play area, aspect is within 3% of 1.6 and widthMm within 5% of 600; `rejectsBadLayouts` covers 3 markers, a duplicate id and a crossed order.
  - `PoseTrackerTest.handOverMarkers`: 4 → FULL; drop 1 → PARTIAL with the 4th corner within 2 px of truth after a small camera shift; drop 2 → HELD; still dropped at +5001 ms → LOST; restore 3 → PARTIAL.
  - `MarkerPipelineTest.cameraMoveKeepsTableCoordinates`: the same table with cards rendered from two different camera corner sets; the per-frame-corner detection centres match within 0.01.
- [ ] **Step 2: Run them and watch them fail.**
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Verify.** Run `./gradlew :vision:test :core:test`. Everything passes, including all existing detector tests.
- [ ] **Step 5: Commit.** `feat(vision): ArUco corner markers, calibration and per-frame pose`

### Task 3: Server — printable marker sheet

**Files:**
- Modify: `server/src/main/kotlin/com/gcgtracker/server/TableServer.kt`, `server/src/main/resources/web/index.html` (small link)
- Test: `server/src/test/kotlin/com/gcgtracker/server/TableServerTest.kt`

**Interfaces:**
- Consumes: `MarkerPatterns` (Task 1).
- Produces: `GET /markers`, a self-contained HTML page with an A4 `@page` and four inline SVG markers. Each marker's SVG has `width="40mm" height="40mm"` and is drawn from `MarkerPatterns.bits` (6×6 cells), with ≥ 10 mm white margin and a label ("Marker 1 of 4" … no ids needed). It also carries the note "Print at 100% (no 'fit to page')" and placement instructions in one sentence.

- [ ] **Step 1: Write the failing test.** `markerSheetServed`: 200, text/html, contains 4 `<svg` elements each with `width="40mm"`, and the cell rects match `MarkerPatterns.bits(0)` (count black cells).
- [ ] **Step 2: Run it and watch it fail.**
- [ ] **Step 3: Implement.** Also add a "Print corner markers" link to the phone page footer.
- [ ] **Step 4: Verify.** Run `./gradlew :server:test` and `node web-tests/phone.spec.mjs`. Both pass.
- [ ] **Step 5: Commit.** `feat(server): printable corner marker sheet`

### Task 4: App — camera choice, resolution and fps, focus and exposure lock

**Files:**
- Create: `app/src/main/java/com/gcgtracker/app/camera/{CameraChoice.kt,CameraChoiceLogic.kt,ResolutionPolicy.kt}`
- Modify: `app/src/main/java/com/gcgtracker/app/camera/{CameraPipeline.kt,CameraCompose.kt}`, `AppGraph.kt`, `table/LogDrawer.kt` (Camera switch), `table/TableScreen.kt` (unplug banner), `setup/SetupScreen.kt` (camera choice + camera list), and the snapshot JSON (camera id, facing, resolution).
- Test: `app/src/test/java/com/gcgtracker/app/camera/{CameraChoiceLogicTest.kt,ResolutionPolicyTest.kt}`

**Interfaces:**
- Produces:
  - `enum class CameraSource { TABLET, USB }`, persisted in app preferences (not in TableSetup). `AppGraph.cameraSource: StateFlow<CameraSource>` and `fun setCameraSource(s)`.
  - `data class CameraInfo(val id: String, val facing: String /* back|front|external */, val maxSize: String)` and `object CameraChoiceLogic`:
    - `fun pick(source, available: List<CameraInfo>): CameraInfo?` (USB → first external; TABLET → first back);
    - `fun bannerFor(source, available): CameraBanner?`, where `CameraBanner.NoUsbCamera` gives "No USB camera found — this tablet may not support USB webcams for apps" and `CameraBanner.UsbUnplugged` gives "USB camera disconnected" with action "Switch to tablet camera";
    - `fun requiresRedoSetup(anchor: Anchor): Boolean` (TAPPED → true).
  - `object ResolutionPolicy { val LADDER = listOf(4032, 2560, 1920); fun next(currentWidth: Int, measuredFps: Double): Int? }` returns the next lower width when fps < 5.0, or null to keep. The remembered width per camera id is stored in preferences.
  - `CameraPipeline(..., source: CameraSource)` selects via a CameraSelector filter on `CameraInfo` (external lens facing for USB), and rebinds when the source changes. It uses a ResolutionSelector with `ResolutionStrategy(Size(width, width*3/4), FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)` and no aspect constraint. `fun lockFocusAndExposure(viewPoint: PointF)` uses `startFocusAndMetering` with `disableAutoCancel()`. `val availableCameras: StateFlow<List<CameraInfo>>` is refreshed on USB attach/detach (register for `UsbManager.ACTION_USB_DEVICE_ATTACHED/DETACHED` and re-query the provider).
  - The fps measure is frames processed per second over the first 3 s after binding, reported by DetectionLoop or the pipeline.

- [ ] **Step 1: Write the failing tests.** `CameraChoiceLogicTest` covers `pick`, `unpluggedExternalOffersSwitch`, `noUsbCameraMessage` and `requiresRedoSetup`. `ResolutionPolicyTest` covers stepping 4032 → 2560 → 1920 → null at 4.9 fps, and keeping the size at 5.0 fps.
- [ ] **Step 2: Run them and watch them fail.**
- [ ] **Step 3: Implement.** Setup step 1 gets "Camera: Tablet / USB" plus the list of every reported camera (id, facing, max size). The Log drawer's Debug section gets the Camera switch and **Re-focus**. The table screen shows the unplug banner. Snapshot JSON gains `"camera": {"id","facing","width","height"}`.
- [ ] **Step 4: Verify.** Run `./gradlew test :app:assembleDebug :app:lintDebug`. Everything passes.
- [ ] **Step 5: Commit.** `feat(app): choose tablet or USB camera; adaptive resolution; focus/exposure lock`

### Task 5: App — marker setup flow, per-frame pose, banners, docs

**Files:**
- Modify: `app/src/main/java/com/gcgtracker/app/setup/{SetupScreen.kt,SetupLogic.kt}`, `camera/{DetectionLoop.kt,CameraCompose.kt}`, `table/{TableScreen.kt,OverlayMapper.kt,TableOverlay.kt}`, `AppGraph.kt`, `README.md`
- Test: `app/src/test/java/com/gcgtracker/app/camera/DetectionLoopTest.kt` (extend), `app/src/test/java/com/gcgtracker/app/setup/SetupLogicTest.kt` (extend)

**Interfaces:**
- Consumes: Task 2's MarkerFinder, MarkerCalibration, PoseTracker, Homography, CardDetector APIs and `markerWarpWidth` / `expectedCardAreaFrac`; Task 4's CameraPipeline and CameraChoiceLogic.
- Produces:
  - DetectionLoop handles MARKERS setups. Per frame it finds markers, then `PoseTracker.update`. It publishes `val pose: StateFlow<Pose?>` and runs `CardDetector.detect(frame, pose.innerCorners)` when the status is FULL, PARTIAL or HELD.
  - When LOST it reports nothing: no detections and no `onDetections` call, the same as the image-size guard.
  - The image-size guard is skipped for MARKERS setups.
  - The `CardDetector` for marker setups is created with `warpWidth = markerWarpWidth(layout)` and `expectedCardAreaFrac`.
  - The overlay's table→image mapping uses the latest pose's corners (a `Homography` re-cornered per pose) instead of setup.corners when anchor is MARKERS.

- [ ] **Step 1: Write the failing tests.**
  - `DetectionLoopTest`:
    - marker setup + LOST pose → no report;
    - FULL → detect is called with the pose corners;
    - tapped setup with a different frame size → still dropped.
  - `SetupLogicTest.markerSetupFromCalibration`: builds a TableSetup with anchor MARKERS, layout, aspect from calibration, the default zones for the chosen view, and corners = inner corners.
- [ ] **Step 2: Run them and watch them fail.**
- [ ] **Step 3: Implement.**
  - **Setup step 1:**
    - "Use corner markers" (preselected when 4 markers are seen) or "Tap corners".
    - In marker mode: a live preview outlines each found marker and labels its corner. Next is enabled only when calibration succeeds; on failure the calibration message shows inline.
    - The aspect slider is hidden in marker mode.
  - **Table screen:** the banner "Can't see the corner markers" shows while the pose is LOST.
  - **README:**
    - Printing the markers (open http://<tablet>/markers, print at 100%).
    - Placement (one at each corner of the play area, just outside where cards go).
    - Moving the camera is fine.
    - Choosing a USB camera, and what "No USB camera found" means.
- [ ] **Step 4: Verify.** Run the full verification command. Everything passes.
- [ ] **Step 5: Commit.** `feat(app): corner-marker setup and live re-anchoring`
