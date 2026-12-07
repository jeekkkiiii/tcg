# Corner markers, USB camera, sharper frames — Design

Date: 2026-12-07
Status: approved (2026-12-07) with the camera-switch addition below

## Intent and why

At the table (Galaxy Tab S9+, SM-X810, One UI 9 / Android 17; black table, unsleeved cards), the user found two problems.

1. **The play area is pinned to the camera picture.** Setup stores the four tapped corners as image pixels. If the tablet moves or gets bumped, the play area no longer lines up with the table. The user wants it to behave like AR: the play area stays locked to the table and the camera can move.
2. **Image quality.** The user thinks the tablet camera's quality is too poor and wants to plug in a USB webcam.

The user chose **printed corner markers** over Android's AR tracking (ARCore) and over keeping the tapped corners. ARCore only works with the tablet's own camera, tracks poorly on featureless black tables, and gives the app lower-resolution images. Markers work with any camera, work on a black table, and survive camera movement.

## Goals

- **Marker sheet.** Four printable square markers (OpenCV ArUco, dictionary `DICT_4X4_50`, ids 0–3, 40 mm black square including a white quiet zone printed around it). The tablet's server serves a print page at `/markers` (an A4 page with the four markers at exact physical size and a "print at 100%" note). The README links to it.
- **Marker setup.** The user places one marker at each corner of the play area, just outside where cards go. Setup step 1 offers **Use corner markers** (the default once the app sees four markers) or **Tap corners** (the existing fallback). With markers there is no tapping. The app finds the four markers and records which marker id sits at which play-area corner (TL/TR/BR/BL as seen at setup). The play-area corner is each marker's corner nearest the play area's centre.
- **Live re-anchoring.** Every analysed frame, the app finds the markers and recomputes the image→table homography. The play area, the player zones, card positions and the overlay stay locked to the table while the camera moves.
  - **All 4 markers seen:** full homography.
  - **Exactly 3 seen:** update with an affine estimate from those 3 (holds well for small moves).
  - **Fewer than 3:** keep the last good homography.
  - **No marker seen for more than 5 s while frames arrive:** show a "Can't see the corner markers" banner, and pause card detection so cards aren't aged out against a stale view (same rule as the existing "camera view changed" guard).
- **Markers as a ruler.** The physical distance between markers (in mm, measured through the markers' known 40 mm size) gives:
  - the table's aspect, which replaces the aspect slider in marker mode;
  - the expected card size in table units (63 × 88 mm). The detector uses it to tighten the area check (expected area ±35%) and to seed its typical-size estimate. The running estimate stays as a fallback.
- **Camera choice.** Setup gets **Camera: Tablet / USB**. "USB" uses CameraX's external lens facing. Setup lists every camera the tablet reports (id, facing, max resolution), so the user can see whether a plugged-in webcam is recognised. If no external camera is reported, it says so plainly: "No USB camera found — this tablet may not support USB webcams for apps". The choice is saved with the setup. **Both cameras are always available** (user requirement):
  - **In setup:** the Camera choice, Tablet or USB.
  - **During a game:** a **Camera: Tablet / USB** switch in the Log drawer.
    - In marker mode, switching keeps the setup: the new camera re-finds the markers, and the zones and cards stay valid in table coordinates.
    - In tapped mode, switching shows the existing "Camera view changed — redo setup" banner.
  - **If the USB camera is unplugged mid-game:** a banner offers "Switch to tablet camera" with one tap. The app never switches silently.
- **Sharper frames.** Analysis resolution rises from 1920×1440 to the highest 4:3 size up to 4032×3024 that keeps processing at 5 fps or faster on the device. If that's too slow, it falls back to 2560×1920. The detector warps only the play area, at a resolution derived from physical size (about 2 px per mm, capped at 2400 px on the long side), so a bigger frame adds detail where the cards are. Once the play area is found, the app locks focus and exposure, metered on the play area's centre, through CameraX `startFocusAndMetering` with auto-cancel disabled. A **Re-focus** action in the Debug section of the Log drawer re-runs it.

## Non-goals

- ARCore or any motion-sensor tracking.
- Bundling a USB camera driver (libusb/UVC library). This is only revisited if the Tab S9+ doesn't report USB webcams through Android's camera system.
- Recognising cards from their art, or any change to the tap-to-identify flow.
- Tracking the camera's full 3D position. The homography per frame is enough for a flat table.

## Anti-goals

- **No silent misalignment.** The overlay must never draw stats against a stale homography without telling the user: either a fresh pose, a held pose within a few seconds, or the banner.
- **No wasted setup.** Setup must not get slower than today's (place markers, then confirm the boxes).

## Constraints

- **Saved setups.** Existing tapped-corner setups keep loading and working: `TableSetup` gains fields with defaults, and tapped mode stays the default for old setups.
- **OpenCV versions.** ArUco is in OpenCV's `objdetect` module in 4.7 and later. The JVM tests use openpnp 4.9.0-0 and Android uses 4.12.0, so the builder must confirm `org.opencv.objdetect.ArucoDetector` exists in both.
- **Performance.** Marker detection plus card detection must keep the analysis at 5 fps or faster on the Tab S9+ (Snapdragon 8 Gen 2). Run marker detection on a downscaled grey frame when the markers are large enough, and refine the corners at full resolution.
- **No device here.** Everything camera-side is checked by the user. The Snapshot feature (which now also records the camera id and resolution) is the feedback path.

## Approaches considered (user picked 1)

1. **Printed ArUco corner markers (chosen).** Works with any camera and on dark tables, survives movement, and acts as a ruler. The cost: printing a sheet, and markers can be covered.
2. **ARCore anchors.** Nothing on the table, but it works with the built-in camera only, tracks poorly on plain black surfaces, and gives lower-resolution CPU images. It works against both goals.
3. **Keep tapped corners.** No change, so the camera must not move.

## Decided

- Markers (approach 1), with tapped corners kept as a fallback.
- Camera choice between the tablet and USB; whether USB works is settled on the user's tablet by the camera list.
- The tablet is a Galaxy Tab S9+.

## Calls made by the designer (answers to the builder check)

1. **Data model.**
   - `TableSetup` gains `anchor: Anchor = TAPPED` (enum `TAPPED`, `MARKERS`) and `markers: MarkerLayout? = null`, where `MarkerLayout(idTL, idTR, idBR, idBL, widthMm, heightMm)`.
   - The table frame is the quad through each marker's inner corner (the corner nearest the quad's centre), mapped to the unit square (0..1 × 0..1, y = 1 at the TL/TR-opposite edge as today).
   - In marker mode `corners` still holds those four inner corners in image pixels as seen at setup (the initial pose, and valid for the codec). Tapped mode is unchanged and stays pinned to the picture.
2. **Aspect and scale are frozen at setup.**
   - `widthMm` is the mean of the top and bottom edge lengths; `heightMm` is the mean of the left and right edges. Both are measured with the markers' known 40 mm size as the ruler (each marker's own homography gives its local mm-per-pixel).
   - `tableAspect = widthMm / heightMm`. Hand-placed markers that aren't a perfect rectangle are fine: the four-point homography handles the skew.
3. **Pose states.**
   - 4 markers: full homography.
   - 3 markers: affine update from those three, with no time limit (small error, refreshed every frame).
   - Fewer than 3 for more than 5 s: banner, and card detection paused.
   - The banner clears as soon as 3 or more markers are seen again.
4. **Card-size check.** The expected card area is derived from `heightMm`, which is fixed at setup. When it is known it replaces `minAreaFrac`/`maxAreaFrac` with expected area ±35%, and seeds the typical-size history. Tapped mode keeps today's behaviour.
5. **Warp size is pinned at setup** (about 2 px/mm, long side capped at 2400 px) and stays fixed for the session, so the detector's history stays valid.
6. **Setup UI.**
   - Live preview with each found marker outlined and labelled with its corner.
   - Corners are assigned by image position at setup (top-left marker = TL, and so on), so any id permutation works.
   - The app refuses with "Place all four markers so they form a box around the play area" unless it sees exactly 4 distinct ids forming a convex quad.
   - The view choice (behind a player / end of table) and the zone boxes work as today, on the warped still.
7. **Resolution.**
   - When the camera binds, the app picks the highest size up to 4032 px wide, in any aspect (USB webcams are often 16:9 only), and measures processing fps over the first 3 s.
   - Below 5 fps it rebinds at the next lower size (2560 px, then 1920 px) and remembers the choice per camera id.
   - The snapshot JSON records the camera id, facing and resolution.
8. **USB cameras with no 4:3 mode** use whatever aspect they offer. Nothing in the pipeline assumes 4:3; the image size is stored with the setup as today.
9. **ArUco availability:** `org.opencv.objdetect.ArucoDetector` exists in both openpnp 4.9.0-0 and opencv 4.12.0 (checked).

## Left to the builder

- Marker detection parameters, the downscale factor, and the homography smoothing (a light EMA on the corners to reduce jitter, reset on large jumps).
- The exact resolution-selection logic and frame-rate measurement.
- The print page's layout.
- Test strategy: synthetic frames with rendered ArUco markers at known poses (OpenCV can generate the marker images) under camera moves and partial occlusion, and a held-pose timeout test.
