# End-of-table view, dark-card detection, debug snapshot — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Let the tablet sit at the end of the table, detect dark card fronts on dark tables, and let the user capture real camera frames for tuning.

**Architecture:** One new `TableView` field on core's `TableSetup` (serialized with a default) drives the tracker's rested axis, the setup screen's zone defaults and the phone's card order. A CLAHE step goes into `CardDetector`'s pipeline. The snapshot is served by the existing Ktor server through an injected provider.

**Tech Stack:** As before: Kotlin, OpenCV (openpnp 4.9.0-0 in tests, 4.12.0 on Android), Ktor 3.6.2, Compose, plain JS and Playwright.

**Spec:** `docs/superpowers/specs/2026-12-07-end-view-and-dark-cards-design.md`

## Global Constraints

- Saved `setup.json`/`game.json` from the current release keep loading. `TableSetup.view` defaults to `PLAYER_SIDE`.
- All existing tests stay green: `python3 -m unittest discover -s tools/tests && ./gradlew test :app:assembleDebug :app:lintDebug && node web-tests/phone.spec.mjs`.
- Snapshot endpoints are read-only and LAN-only like the rest of the server. Files are written only to the app's own storage.
- Packages are `com.gcgtracker.*`. No model identifiers, user names or emails anywhere.

## Review Focus

1. **Old saved setups:** a `setup.json` without a `view` field loads as PLAYER_SIDE. Pinned by `TableSetupJsonTest.missingViewDefaultsToPlayerSide` (Task 1).
2. **Rested detection in end view:** a horizontal card is upright and a vertical card is rested, with the same dead band. Pinned by `TrackerTest.endViewRotatesRestedAxis` (Task 1).
3. **False positives from CLAHE:** an empty noisy table and a printed mat must still give zero detections. Pinned by the existing `noCardsNoDetections` plus a new black-table empty-frame test (Task 1).
4. **Phone order in end view:** each player's cards are listed in their own left-to-right order. Pinned by `phone.spec.mjs › end view orders each side from its owner's seat` (Task 2).
5. **Snapshot before any frame or setup:** the endpoint returns 404, not an error page or a crash. Pinned by `TableServerTest.snapshotMissingIs404` (Task 3).

---

### Task 1: TableView in core, rotated rested axis, CLAHE in the detector

**Files:**
- Modify: `core/src/main/kotlin/com/gcgtracker/core/track/Geometry.kt` (`enum class TableView { PLAYER_SIDE, TABLE_END }` @Serializable; `TableSetup(..., val view: TableView = TableView.PLAYER_SIDE)`)
- Modify: `core/src/main/kotlin/com/gcgtracker/core/track/Tracker.kt`. `restVote` and `initialRested` take the view. For TABLE_END, measure the angle as `fold(deg + 90)`, so horizontal (90°) counts as upright.
- Modify: `vision/src/main/kotlin/com/gcgtracker/vision/CardDetector.kt`. Add `DetectorConfig.contrastBoost: Boolean = true`, `claheClip: Double = 2.0`, `claheTile: Int = 16` (re-measured; 3.0/8 regresses under realistic noise). Apply CLAHE to the warped grey image before the blur. Create the CLAHE object once per detector and release it in `release()` if the API allows.
- Create: `vision/src/test/resources/cards/{barbatos-front,card-back}-300.png`, copied from `/tmp/claude-0/s/752276094461/scratchpad/real/{front,back}-300.png` (the user's own photos, 300×419).
- Create: `vision/src/test/kotlin/com/gcgtracker/vision/RealCardTable.kt`, a test helper. It composites card images onto a flat grey table (luminance L) at given positions in top-down space (1600×1000, long side `cardLong` × table height), warps to `testSetup.corners` (1920×1440), adds Gaussian noise σ6 with a fixed seed, then applies gain. Reference: `/tmp/claude-0/s/752276094461/scratchpad/ScratchRealCardsTest2.kt` `render()`.
- Tests: `core/.../track/TrackerTest.kt`, `core/.../track/TableSetupJsonTest.kt` (new), `vision/.../CardDetectorTest.kt`

**Interfaces:**
- Produces: `TableView`, `TableSetup.view`. Later tasks read `setup.view`.

- [ ] **Step 1: Write the failing tests.**
  - `TableSetupJsonTest.missingViewDefaultsToPlayerSide`: decode JSON without `view` and expect PLAYER_SIDE. Also a round-trip with TABLE_END.
  - `TrackerTest.endViewRotatesRestedAxis`: with a TABLE_END setup, a card at 90° confirms as not rested, and one at 0° as rested. The dead band holds at 45° ±5° noise around 90°.
  - `CardDetectorTest.darkFrontOnBlackTableIsDetected`: RealCardTable with 6 Barbatos fronts, L=30, gain 1.0, cardLong 0.12. After 4 frames, ≥5 of 6 are detected within 0.03 of their centers. Before the fix this finds 0.
  - `CardDetectorTest.cardBackOnBlackTableIsDetected`: 6/6.
  - `CardDetectorTest.emptyBlackTableNoDetections`: L=30, gain 1.6, no cards gives 0.
- [ ] **Step 2: Run them and watch them fail.** `./gradlew :core:test :vision:test`. Expected: the new tests FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Verify.** Run `./gradlew :core:test :vision:test`. Everything passes, including all existing detector tests.
- [ ] **Step 5: Commit.** `feat: end-of-table view in core; contrast boost for dark cards`

### Task 2: Setup screen setting, phone order, end-view zone defaults

**Files:**
- Modify: `app/src/main/java/com/gcgtracker/app/setup/SetupScreen.kt` and `SetupLogic.kt`. Step 1 gets a two-option choice, "Where is the tablet?": "Behind a player" or "End of the table". In TABLE_END the zone defaults are the left half for the left player and the right half for the right player, each inset 3%. There's a "Player on the left: A / B" toggle (default A on the left). Changing the view resets the zone boxes to the defaults for that view. The choice is saved in `TableSetup.view`.
- Modify: `core/.../game/GameView.kt` and `Model.kt`. Add `tableView: TableView = PLAYER_SIDE` to GameView, taken from the session's current setup.
- Modify: `server/src/main/resources/web/app.js`. In TABLE_END, a side's cards are ordered by its owner's seat. The owner of the side whose cards have the smaller mean x (the left side) sees y ascending; the right side sees y descending. With no cards, use the zone rule: ordering is per side, so a side with no cards needs no order. PLAYER_SIDE is unchanged.
- Modify: `server/src/main/kotlin/com/gcgtracker/server/DevMain.kt`. If env `GCG_VIEW=TABLE_END`, apply a TABLE_END setup and place Side A cards at x≈0.2 and Side B at x≈0.8 with varied y.
- Modify: `README.md`. Explain the "Where is the tablet?" setting.
- Tests: `app/src/test/.../SetupLogicTest.kt` (end-view zone defaults; switching the view resets zones), `web-tests/phone.spec.mjs` (a new test that starts the server with `GCG_VIEW=TABLE_END` and checks seat A and seat B ordering), `core` GameView test (tableView reflects setup).

**Interfaces:**
- Consumes: `TableSetup.view` (Task 1).
- Produces: `GameView.tableView`.

- [ ] **Step 1: Write the failing tests.**
- [ ] **Step 2: Run them and watch them fail.**
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Verify.** Run the full verification command. Everything passes.
- [ ] **Step 5: Commit.** `feat: choose tablet position in setup; phones order cards per seat in end view`

### Task 3: Debug snapshot and "Show detections"

**Files:**
- Modify: `server/src/main/kotlin/com/gcgtracker/server/TableServer.kt`. Add an optional constructor parameter `snapshot: () -> DebugSnapshot? = { null }`, where `data class DebugSnapshot(val png: ByteArray, val setupJson: String, val takenAtMs: Long)`. Routes: `GET /debug/snapshot.png` returns `image/png` or 404; `GET /debug/setup.json` returns `application/json` or 404; `GET /debug` returns a tiny HTML page with both links and the time it was taken, or "No snapshot yet — tap Snapshot on the tablet".
- Modify: `app/.../camera/CameraPipeline.kt`. Add `fun latestFramePng(): ByteArray?`, encoded from the latest frame on a background thread via `withLatestFrame` + `Bitmap.compress(PNG)`. Modify `app/.../AppGraph.kt` to hold the latest `DebugSnapshot` and pass the provider to TableServer.
- Modify: `app/.../camera/DetectionLoop.kt` and `CameraCompose.kt`. Expose the last raw detections (`StateFlow<List<Detection>>`).
- Modify: `app/.../table/TopBar.kt`, `TableScreen.kt` and `TableOverlay.kt`. Add a **Snapshot** button that saves a snapshot and shows a toast with "Saved — open http://<ip>:<port>/debug on a phone". Add a **Show detections** toggle (in the Log drawer or as a small chip, off by default) that draws each raw detection as a thin cyan rotated rectangle, mapped table → image → view.
- Modify: `README.md`. Add a "Sending a snapshot for tuning" section.
- Tests: `server/.../TableServerTest.kt` (`snapshotMissingIs404`, `snapshotServedWhenPresent`, `debugPageListsLinks`), and an app unit test for any pure helper (e.g. the rotated rectangle corners for a Detection).

**Interfaces:**
- Consumes: TableServer, CameraPipeline, DetectionLoop as they exist.
- Produces: `DebugSnapshot`, `TableServer(…, snapshot = …)`.

- [ ] **Step 1: Write the failing tests.**
- [ ] **Step 2: Run them and watch them fail.**
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Verify.** Run the full verification command. Everything passes.
- [ ] **Step 5: Commit.** `feat: debug snapshot and raw detection overlay`
