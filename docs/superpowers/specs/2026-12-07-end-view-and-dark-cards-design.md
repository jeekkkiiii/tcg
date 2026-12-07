# End-of-table view, dark cards on dark tables, debug snapshot — Design

Date: 2026-12-07
Status: approved (end-of-table view approved by the user; detection fix and snapshot follow from debugging their table)

## Why

First real use, on a black table with unsleeved cards:

1. The user wants to put the tablet at the **end of the table, between the two players**, rather than behind a player.
2. Card **backs** are detected but **fronts are not**. Gundam card fronts are full-art with near-black borders and panels, so on a black table most of the card's outline disappears. The detector looks for luminance edges with fixed Canny thresholds (50/150) and needs a closed, rectangular outline.

## Evidence (debugging)

Real card images composited on a simulated black table and warped to the 45° camera view: 6 cards per scene, 96 scenes across official card art, the user's own Barbatos front and card back, table luminance 12 and 30, and camera gain 1.0 and 1.6.
- **Current detector:** 89/96 found. The worst case is the dark Barbatos front on a table of luminance 30 at gain 1.0, with 0/6 found.
- **Same detector with CLAHE** (contrast-limited adaptive histogram equalisation, clip 3.0, 8×8 tiles) applied to the warped grey image before the blur: 95/96 found, worst case 5/6. No scene got worse.

The real camera may still differ from the simulation (exposure, blur, glare), so a way to capture real frames is part of this change.

## Goals

- **Setting.** Setup gets a "Where is the tablet?" setting with two options: **Behind a player** (the current behaviour, and the default) and **End of the table, between the players**.
- **End-of-table mode:**
  - The zone boxes default to the left and right halves (each inset 3%). The player picks which player is on the left (default: Player A on the left).
  - Rested detection is rotated 90°: a card whose long axis points across the table toward a player (horizontal in the corrected view) is upright, and a card pointing toward or away from the tablet (vertical) is rested. Same dead band, rotated.
  - The phone lists each player's cards in their own left-to-right order. The player on the left (low x) faces +x, so their left-to-right is y ascending. The player on the right faces −x, so theirs is y descending. Spectators get each side in its owner's order.
- **Detection.** CLAHE contrast boost becomes part of the detector pipeline, on by default and switchable in `DetectorConfig`.
- **Debug snapshot.** The tablet top bar gets a **Snapshot** button. It saves the latest raw camera frame (PNG) and the current setup (JSON). The phone server serves the latest snapshot at `/debug/snapshot.png` and `/debug/setup.json`, so the user can download them on a phone and send them for tuning. An optional **Show detections** toggle draws the detector's raw results (before tracking) as outlines on the tablet's video.

## Non-goals

- Automatic detection of where the tablet sits.
- Any change to the tracker beyond the rested axis.
- Uploading snapshots anywhere automatically.

## Approaches

Only one sensible approach was considered for each part:
- **View setting:** a field `view: TableView { PLAYER_SIDE, TABLE_END }` on the existing `TableSetup`, defaulting to `PLAYER_SIDE` so older saved setups still load. The setup screen, tracker and phone page all read it.
- **Dark cards:** CLAHE before edge detection was measured and helps without regressions. Colour-channel edges and background-colour masks were set aside: dark-on-black looks the same in every channel, and the mask approach loses the black regions of the card.

## Constraints

- Existing saved `setup.json` and `game.json` files keep loading (serialization default).
- All existing tests stay green. CLAHE must not create detections on an empty, noisy or printed mat (the existing negative tests cover this).
- Snapshot endpoints are read-only, on the local network only, the same as the rest of the server. Nothing is written outside the app's files directory.

## Left to the builder

The exact UI wording and layout of the setting, toggle and button; the PNG encoding path on Android; the test fixtures. Use the user's Barbatos card photo (cropped, 300×419) as a real dark-card fixture.
