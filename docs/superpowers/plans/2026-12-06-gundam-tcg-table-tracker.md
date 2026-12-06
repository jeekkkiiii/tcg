# Gundam TCG Table Tracker Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** An Android tablet app that watches a Gundam Card Game table through its camera, overlays each card's live AP/HP, and serves a web page so phones on the same Wi-Fi can view and edit the same stats.

**Architecture:** Gradle multi-project in Kotlin. `core` is pure Kotlin: card database, game state, stat math, commands, undo, tracker and persistence. It is fully unit-tested on the JVM. `vision` wraps OpenCV: perspective correction plus card detection, tested on the JVM against synthetic images. `server` is an embedded Ktor server (HTTP + WebSocket) that also serves the plain HTML/JS phone page from its resources. `app` is the Android shell: CameraX, the setup screen, the Compose overlay and the edit sheet. All game logic lives in `core`, so the Android code is only wiring and UI.

**Tech Stack:** Kotlin, Gradle (Kotlin DSL + version catalog), kotlinx.serialization, kotlinx.coroutines, OpenCV Java API (`org.openpnp:opencv:4.9.0-0` on the JVM, `org.opencv:opencv:4.9.0` on Android), Ktor 3.6.2 (CIO + WebSockets), CameraX 1.7.0, Jetpack Compose, ZXing core 3.5.4, Python 3 stdlib (card scraper), Playwright (phone page tests, pre-installed).

**Spec:** `docs/superpowers/specs/2026-12-06-gundam-tcg-table-tracker-design.md`

## Global Constraints

- Android 8.0 (API 26) minimum (`minSdk = 26`).
- English cards only. Database source: `https://www.gundam-gcg.com/en/cards/`. Every released English set plus tokens.
- No internet needed during a game. Only the local Wi-Fi is used. The card database is bundled in the app.
- Phones use a browser only (any phone, iPhone included). No logins, no app install.
- Server binds `0.0.0.0`, port `8080`, falling back to the first free port in `8081..8090`.
- Back camera. The tablet sits at one side of the table, about 45° down. Its own side is Player A by default.
- Nothing is dropped silently. A card with stats only leaves the game through an explicit **Removed** (or **New Game**).
- Any screen can edit any card. Every edit is logged with who made it. **Undo** reverts the most recent edit.
- Package `com.gcgtracker` throughout. App name shown on the tablet: "GCG Table Tracker".
- No model identifiers, user names or emails in code, commits or docs.
- Debug-signed APK with a committed debug keystore (`app/debug.keystore`, standard `android`/`androiddebugkey` credentials), so APKs built locally and on CI install over each other.

## Review Focus

1. **A hand sweeps over several cards for about 2 s.** No "removed?" prompts, no new "?" cards, all stats intact. Pinned by `TrackerTest.handSweepCausesNoLossOrGhosts` (Task 5).
2. **Tablet and a phone edit the same card at the same moment.** Both edits apply in order and neither is lost. Pinned by `TableServerTest.concurrentEditsBothApply` (Task 8).
3. **Two copies of the same card sit side by side and move.** Their stats never swap. Pinned by `TrackerTest.adjacentCardsKeepIdentity` (Task 5).
4. **A phone loses Wi-Fi or the tablet app restarts.** The page shows "Reconnecting…" and then the current state, with no duplicated edits. Pinned by `phone.spec.mjs › reconnects after server restart` (Task 9) and `GameSessionRestoreTest` (Task 6).
5. **Damage beyond HP, debuffs below zero, Undo after Removed.** Damage never goes below 0. AP displays floored at 0. HP at or below 0 shows "Destroyed?". Undo brings a removed card back. Pinned in `GameSessionTest` (Task 4).

---

## File Structure

```
settings.gradle.kts, build.gradle.kts, gradle/libs.versions.toml, gradlew…
.github/workflows/android.yml          CI: tests + APK artifact + "latest" release
README.md                              Install + how to play guide for the user
tools/fetch_cards.py                   Scrapes official English card list → JSON
tools/tests/test_fetch_cards.py        Parser tests on saved HTML fixtures
tools/tests/fixtures/*.html
core/src/main/kotlin/com/gcgtracker/core/
  cards/CardDef.kt                     CardDef, CardKind
  cards/CardDb.kt                      Load bundled JSON, search
  game/Model.kt                        Side, Buff, TableCard, TrackStatus, LogEntry
  game/Stats.kt                        Derived AP/HP math
  game/Command.kt                      Sealed Command hierarchy (serializable)
  game/GameView.kt                     Client-facing snapshot with derived stats
  game/GameSession.kt                  Authoritative state, commands, undo, log
  track/Geometry.kt                    Pt, Detection, ZoneRect, TableSetup
  track/Tracker.kt                     Detections → track events
  persist/SavedGame.kt                 Save/restore format
core/src/main/resources/cards_en.json  Generated card DB
vision/src/main/kotlin/com/gcgtracker/vision/
  Homography.kt                        Corners → warp matrices, point mapping
  CardDetector.kt                      OpenCV detection in table space
server/src/main/kotlin/com/gcgtracker/server/
  TableServer.kt                       Ktor routes + WebSocket protocol
  Protocol.kt                          ClientMessage / ServerMessage
  DevMain.kt                           Desktop dev server with demo table
server/src/main/resources/web/
  index.html, app.js, style.css        Phone page
web-tests/phone.spec.mjs               Playwright tests of phone page
app/src/main/java/com/gcgtracker/app/
  GcgApp.kt                            Application: AppGraph wiring
  AppGraph.kt                          Singletons: CardDb, GameSession, server, stores
  MainActivity.kt                      Compose host, permission, navigation
  camera/CameraPipeline.kt             CameraX preview + analysis → detector
  camera/FrameConverter.kt             ImageProxy → Mat
  setup/SetupScreen.kt                 Corner taps, zone boxes, side names
  setup/SetupStore.kt                  TableSetup persistence
  table/TableScreen.kt                 Preview + overlay + top bar + prompts
  table/OverlayMapper.kt               Table coords → view coords
  table/EditSheet.kt                   Identify / edit panel
  table/JoinDialog.kt                  QR + address
  net/LocalAddress.kt                  Wi-Fi/hotspot IPv4 lookup
  persist/GameStore.kt                 SavedGame file I/O (debounced)
```

---

### Task 1: Toolchain, project skeleton, hello APK

**Files:**
- Create: `settings.gradle.kts`, `build.gradle.kts`, `gradle/libs.versions.toml`, `gradle/wrapper/*`, `gradlew`, `gradlew.bat`, `.gitignore`, `local.properties` (gitignored)
- Create: `core/build.gradle.kts`, `vision/build.gradle.kts`, `server/build.gradle.kts`, `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`, `app/src/main/java/com/gcgtracker/app/MainActivity.kt` (placeholder Compose "Hello"), `app/debug.keystore`
- Test: `core/src/test/kotlin/com/gcgtracker/core/SmokeTest.kt`

**Interfaces:**
- Produces: modules `:core` (kotlin-jvm, JVM 17 target), `:vision` (kotlin-jvm, depends on `:core`, `compileOnly` + `testImplementation` `org.openpnp:opencv:4.9.0-0`), `:server` (kotlin-jvm + `application`, depends on `:core`), `:app` (Android, depends on `:core`, `:vision`, `:server`, `implementation("org.opencv:opencv:4.9.0")`). JUnit 5 with `kotlin("test")` in every JVM module.

- [ ] **Step 1: Install the Android SDK.** Download `https://dl.google.com/android/repository/commandlinetools-linux-9862592_latest.zip` into `$HOME/android-sdk/cmdline-tools/latest`. Run `sdkmanager --licenses` (yes to all), then install `platform-tools`, the newest stable `platforms;android-NN` and the matching `build-tools`. Write `sdk.dir=$HOME/android-sdk` to `local.properties`.
- [ ] **Step 2: Create the Gradle build.** Use the wrapper and versions AGP 9.5.3 / Gradle 9.9.3 / Kotlin 2.5.0 / Compose BOM 2026.12.00 / CameraX 1.7.0 / Ktor 3.6.2 / kotlinx.serialization 1.13.0 / ZXing 3.5.4. Set `compileSdk` and `targetSdk` to the platform installed in Step 1. If sync fails on a version-compatibility error, step down to AGP 8.13.2 + Gradle 8.14.3 and the newest Compose BOM that accepts that compileSdk, and record the final set in `libs.versions.toml`. Generate `app/debug.keystore` with `keytool -genkeypair -keystore app/debug.keystore -storepass android -alias androiddebugkey -keypass android -keyalg RSA -validity 10000 -dname "CN=Android Debug,O=Android,C=US"` and point the `debug` signingConfig at it. Add `.gitignore` entries for `build/`, `.gradle/`, `local.properties`, `tools/.cache/` and `*.apk`.
- [ ] **Step 3: Write the smoke test.** `SmokeTest.coreModuleRuns()` asserts `1 + 1 == 2`.
- [ ] **Step 4: Verify.** Run `./gradlew test :app:assembleDebug`. Expected: BUILD SUCCESSFUL and `app/build/outputs/apk/debug/app-debug.apk` exists.
- [ ] **Step 5: Commit.** `git add -A && git commit -m "build: project skeleton with core, vision, server and app modules"`

### Task 2: Card database scraper and bundled card list

**Files:**
- Create: `tools/fetch_cards.py`, `tools/tests/test_fetch_cards.py`, `tools/tests/fixtures/{GD01-001,GD01-088,GD01-100,GD03-104,T-011,R-002}.html` (download each from `https://www.gundam-gcg.com/en/cards/detail.php?detailSearch=<ID>`), `tools/tests/fixtures/list_GD01.html` (POST `package=616101` to `index.php`)
- Create (generated): `core/src/main/resources/cards_en.json`

**Interfaces:**
- Produces: `cards_en.json`, a JSON array sorted by `id`, of objects `{"id":"GD01-001","name":"Gundam","kind":"UNIT","ap":3,"hp":3,"set":"GD01","pilotName":null}`. `kind` is one of `UNIT, PILOT, COMMAND_PILOT, BASE, EX_BASE, TOKEN_UNIT`. For `PILOT` and `COMMAND_PILOT`, `ap` and `hp` are the bonuses.
- Python functions: `parse_detail(html: str, card_id: str) -> dict | None` (returns None for kinds that aren't tracked) and `parse_list(html: str) -> list[str]` (base ids, `_pN` alternate arts removed, order kept, deduplicated).

Site facts (verified on 2026-12-06): The list page is `POST https://www.gundam-gcg.com/en/cards/index.php` with form field `package=<data-val>`. Package ids come from `a.js-selectBtn-package[data-val]` on the unfiltered GET of the same page; skip `data-val=""`. Card links look like `data-src="detail.php?detailSearch=GD01-001"`. Detail pages have `<h1 class="cardName">` (HTML-escaped, for example `&#039;`), then `<dt class="dataTit">LABEL</dt><dd class="dataTxt…">VALUE</dd>` pairs for `TYPE`, `AP`, `HP` and `Where to get it`, and the effect text in `<div class="dataTxt isRegular">`. TYPE values: `UNIT, PILOT, COMMAND, BASE, RESOURCE, EX BASE, EX RESOURCE, UNIT TOKEN`. A COMMAND with a Pilot ability has AP/HP like `+1`/`+0` and text containing `【Pilot】[Reccoa Londe]`.

- [ ] **Step 1: Write the failing tests** (`unittest`, stdlib only):

```python
def test_unit(self):    self.assertEqual(parse_detail(fx("GD01-001"),"GD01-001"), {"id":"GD01-001","name":"Gundam","kind":"UNIT","ap":3,"hp":3,"set":"GD01","pilotName":None})
def test_pilot(self):   self.assertEqual(parse_detail(fx("GD01-088"),"GD01-088")["kind"], "PILOT"); self.assertEqual(parse_detail(fx("GD01-088"),"GD01-088")["ap"], 2)
def test_command_pilot(self):
    c = parse_detail(fx("GD03-104"),"GD03-104")
    self.assertEqual((c["kind"],c["ap"],c["hp"],c["pilotName"],c["name"]), ("COMMAND_PILOT",1,0,"Reccoa Londe","Reccoa's Shadow"))
def test_token(self):   self.assertEqual(parse_detail(fx("T-011"),"T-011")["kind"], "TOKEN_UNIT")
def test_skipped(self): self.assertIsNone(parse_detail(fx("GD01-100"),"GD01-100")); self.assertIsNone(parse_detail(fx("R-002"),"R-002"))
def test_list(self):
    ids = parse_list(fx("list_GD01"))
    self.assertIn("GD01-001", ids); self.assertNotIn("GD01-001_p1", ids); self.assertEqual(len(ids), len(set(ids)))
```

- [ ] **Step 2: Run them and watch them fail.** `python3 -m unittest discover -s tools/tests -v`. Expected: FAIL / ImportError.
- [ ] **Step 3: Implement `tools/fetch_cards.py`.** Use `urllib.request` and `html.unescape`. Parse `"-"` as 0 and `"+N"`/`"N"` as an int. Take `set` from the id prefix before `-`; for tokens `T-xxx` and EX bases, use the `[XXX]` code in `Where to get it`. The `main()` flow: fetch packages, fetch each list, union the ids, then fetch each detail with a 0.3 s delay. Cache responses in `tools/.cache/<key>.html`. Write the output to `core/src/main/resources/cards_en.json`. Print counts per kind.
- [ ] **Step 4: Run the tests until they pass.** Same command. Expected: 6 tests OK.
- [ ] **Step 5: Generate the database.** Run `python3 tools/fetch_cards.py`. Expected: the output file exists with ≥ 1000 entries, includes `EX_BASE` with ap 0 / hp 3, and has `UNIT` as the largest kind.
- [ ] **Step 6: Commit.** `git add tools core/src/main/resources/cards_en.json && git commit -m "feat: official English card database scraper and bundled card list"`

### Task 3: Card definitions and search

**Files:**
- Create: `core/src/main/kotlin/com/gcgtracker/core/cards/CardDef.kt`, `CardDb.kt`
- Test: `core/src/test/kotlin/com/gcgtracker/core/cards/CardDbTest.kt`

**Interfaces:**
- Produces:
  - `@Serializable enum class CardKind { UNIT, PILOT, COMMAND_PILOT, BASE, EX_BASE, TOKEN_UNIT }`, with `val isBase get() = this == BASE || this == EX_BASE` and `val isPilot get() = this == PILOT || this == COMMAND_PILOT`.
  - `@Serializable data class CardDef(val id: String, val name: String, val kind: CardKind, val ap: Int, val hp: Int, val set: String, val pilotName: String? = null)`
  - `class CardDb(cards: List<CardDef>)` with `fun byId(id: String): CardDef?` and `fun search(query: String, kinds: Set<CardKind>, limit: Int = 20): List<CardDef>`.
  - `companion fun loadBundled(): CardDb` reads the `/cards_en.json` classpath resource. `companion fun fromJson(json: String): CardDb`.
  - `object CardKinds { val TABLE = setOf(UNIT, BASE, EX_BASE, TOKEN_UNIT); val PILOTS = setOf(PILOT, COMMAND_PILOT) }`

- [ ] **Step 1: Write the failing tests** against a small in-test list (Zaku II GD01-010, Char's Zaku II GD01-020, Gundam GD01-001, Amuro Ray PILOT, EX Base EXB-001):

```kotlin
@Test fun nameSubstringCaseInsensitive() = assertEquals(listOf("Zaku II","Char's Zaku II"), db.search("zaku", CardKinds.TABLE).map { it.name })   // prefix match ranks first
@Test fun punctuationIgnored() = assertEquals("Char's Zaku II", db.search("chars zaku", CardKinds.TABLE).first().name)
@Test fun idPrefix() = assertEquals("GD01-001", db.search("gd01-001", CardKinds.TABLE).single().id)
@Test fun kindFilter() = assertTrue(db.search("amuro", CardKinds.TABLE).isEmpty())
@Test fun emptyQueryReturnsNothing() = assertTrue(db.search("  ", CardKinds.TABLE).isEmpty())
@Test fun bundledLoads() { val b = CardDb.loadBundled(); assertEquals(3, b.search("ex base", setOf(CardKind.EX_BASE)).first().hp) }
```

- [ ] **Step 2: Run them and watch them fail.** `./gradlew :core:test --tests '*CardDbTest*'`. Expected: FAIL (unresolved references).
- [ ] **Step 3: Implement.** Normalize by lowercasing and stripping everything except `[a-z0-9 -]`. Every query word must appear in the normalized name or id. Rank: name starts with the query, then a word starts with the first query word, then contains. Ties are broken by name length, then id.
- [ ] **Step 4: Run the tests until they pass.** Same command. Expected: PASS.
- [ ] **Step 5: Commit.** `git commit -am "feat(core): card definitions and name search"`

### Task 4: Game model, stat math, commands, undo and log

**Files:**
- Create: `core/src/main/kotlin/com/gcgtracker/core/game/{Model.kt,Stats.kt,Command.kt,GameView.kt,GameSession.kt}`
- Test: `core/src/test/kotlin/com/gcgtracker/core/game/{StatsTest.kt,GameSessionTest.kt}`

**Interfaces:**
- Consumes: `CardDef`, `CardKind`, `CardDb` (Task 3).
- Produces (all `@Serializable`):
  - `enum class Side { A, B }`
  - `data class Buff(val ap: Int = 0, val hp: Int = 0)`
  - `enum class TrackStatus { VISIBLE, LOST, HIDDEN, RESTORING }`. LOST means a prompt is showing. HIDDEN means "Still here" was chosen. RESTORING means loaded from a save and waiting to be re-linked.
  - `data class TableCard(val trackId: Int, val side: Side, val x: Float, val y: Float, val status: TrackStatus = VISIBLE, val detectedRested: Boolean = false, val restedOverride: Boolean? = null, val ignored: Boolean = false, val card: CardDef? = null, val pilot: CardDef? = null, val damage: Int = 0, val turnBuff: Buff = Buff(), val permBuff: Buff = Buff(), val suggestedLink: Int? = null)`. Here `x` and `y` are normalized 0..1 table coordinates, with y = 1 at the tablet's edge. `val rested get() = !(card?.kind?.isBase ?: false) && (restedOverride ?: detectedRested)`. `fun withStatsFrom(o: TableCard) = copy(card=o.card, pilot=o.pilot, damage=o.damage, turnBuff=o.turnBuff, permBuff=o.permBuff, restedOverride=o.restedOverride, ignored=o.ignored)`.
  - `data class DerivedStats(val ap: Int, val maxHp: Int, val hp: Int, val apTrend: Int, val hpTrend: Int, val destroyed: Boolean)`. Trends are −1/0/+1 against the printed base value. `object Stats { fun of(c: TableCard): DerivedStats? }` returns null when `card == null`.
  - `sealed interface Command`, serialized with a class discriminator `"type"` and these `@SerialName`s: `Identify(trackId, cardId)` "identify"; `IdentifyCustom(trackId, name, ap, hp, isBase: Boolean)` "custom"; `Damage(trackId, delta)` "damage"; `SetPilot(trackId, cardId: String?)` "pilot"; `AddBuff(trackId, ap, hp, permanent: Boolean)` "buff"; `SetRested(trackId, rested: Boolean?)` "rested"; `Ignore(trackId)` "ignore"; `ConfirmRemoved(trackId)` "removed"; `KeepHidden(trackId)` "keep"; `LinkLost(newTrackId, lostTrackId)` "link"; `EndTurn` "endTurn"; `Undo` "undo"; `NewGame` "newGame"; `RenameSide(side, name)` "renameSide". Commands that change stats or turn are undoable. `Undo`, `NewGame` and `RenameSide` are not.
  - `data class LogEntry(val seq: Long, val atMs: Long, val who: String, val text: String)`
  - `data class CardView(val card: TableCard, val stats: DerivedStats?)`, `data class GameView(val version: Long, val sideNames: Map<Side,String>, val turn: Side, val turnNumber: Int, val cards: List<CardView>, val log: List<LogEntry>, val canUndo: Boolean)`. `cards` excludes ignored ones. `log` holds the last 50 entries, newest first.
  - `class GameSession(cardDb: CardDb, clock: () -> Long = System::currentTimeMillis)` with `val view: StateFlow<GameView>`, `fun apply(cmd: Command, who: String): Result<Unit>` (failure for an unknown trackId or cardId), and `fun putCard(card: TableCard)` (public, for tests and the dev server's demo table). It is thread-safe: every mutation goes through one `synchronized(lock)`.

Rules from the spec:
- AP = base + pilot + perm + turn, displayed floored at 0.
- Max HP = base + pilot + perm + turn. HP = max HP − damage.
- `destroyed` = HP ≤ 0.
- Damage is clamped at ≥ 0.
- Bases have no pilot (`SetPilot` on a base fails) and are never rested.
- `EndTurn` clears `turnBuff` on all cards of both sides, flips `turn` and increments `turnNumber` when the turn returns to A.
- `ConfirmRemoved` deletes the card.
- `Identify` on an already identified card ("Change card") replaces the card but keeps damage, buffs and pilot.
- `NewGame` keeps tracked cards but clears all their stats back to unidentified, drops LOST/HIDDEN/RESTORING cards, clears the log and undo stack, and resets the turn to A, turn 1.
- `Undo` restores the before-image of the affected cards, keeping their current `x/y/status/detectedRested`. A removed card is re-inserted with status HIDDEN.
- Log text format: `"<who>: <card name> −2 HP"` (U+2212 minus), `"<who>: Zaku II +1 AP this turn"`, `"<who>: paired Amuro Ray with Gundam"`, `"<who>: ended turn"`, `"<who>: undid “…”"`. Unidentified cards are named "Unknown card".

- [ ] **Step 1: Write the failing tests.**

```kotlin
// StatsTest
@Test fun pilotAndBuffsAdd() { val s = Stats.of(unit(ap=3,hp=4).copy(pilot=pilot(2,1), permBuff=Buff(1,0), turnBuff=Buff(0,2), damage=3))!!
    assertEquals(DerivedStats(ap=6, maxHp=7, hp=4, apTrend=1, hpTrend=1, destroyed=false), s) }
@Test fun apFlooredAtZero() = assertEquals(0, Stats.of(unit(ap=1,hp=3).copy(turnBuff=Buff(-3,0)))!!.ap)
@Test fun destroyedAtZeroOrBelow() = assertTrue(Stats.of(unit(ap=1,hp=3).copy(damage=4))!!.destroyed)
@Test fun unidentifiedHasNoStats() = assertNull(Stats.of(TableCard(1, Side.A, .5f, .5f)))
// GameSessionTest
@Test fun damageClampsAtZero()        // Damage(-5) on 0 damage → damage 0
@Test fun endTurnClearsOnlyTurnBuffsBothSides()  // A and B cards keep permBuff and damage, turnBuff=Buff(); turn flips A→B
@Test fun undoRevertsLastAndKeepsPosition()      // Damage(+2), move card x=.7 via putCard, Undo → damage 0, x .7
@Test fun undoAfterRemovedRestoresAsHidden()     // ConfirmRemoved then Undo → card present, status HIDDEN, stats intact
@Test fun pilotOnBaseRejected()                  // SetPilot on EX_BASE → isFailure
@Test fun logNamesAuthor()                       // apply(Damage(1, 2), "P2") (2 more damage) → view.log[0].text == "P2: Zaku II −2 HP"
@Test fun newGameResetsStatsKeepsTracks()        // identified+damaged card → NewGame → same trackId, card null, damage 0, log empty, turn A/1
@Test fun unknownTrackFails()                    // apply(Damage(99,1)) → isFailure, version unchanged
@Test fun commandJsonRoundTrip()                 // Json decode {"type":"damage","trackId":1,"delta":2} == Damage(1,2)
```

- [ ] **Step 2: Run them and watch them fail.** `./gradlew :core:test --tests '*game*'`. Expected: FAIL.
- [ ] **Step 3: Implement the model, `Stats.of`, the commands and `GameSession`.** Undo stack: `ArrayDeque<UndoEntry>` capped at 100, where `UndoEntry(label: String, before: Map<Int, TableCard?>, turn: Side, turnNumber: Int)`. Bump `version` on every change.
- [ ] **Step 4: Run the tests until they pass.** Same command. Expected: PASS.
- [ ] **Step 5: Commit.** `git commit -am "feat(core): game state, stat math, commands, log and undo"`

### Task 5: Tracker and wiring detections into the session

**Files:**
- Create: `core/src/main/kotlin/com/gcgtracker/core/track/{Geometry.kt,Tracker.kt}`
- Modify: `core/src/main/kotlin/com/gcgtracker/core/game/GameSession.kt` (add `onDetections`)
- Test: `core/src/test/kotlin/com/gcgtracker/core/track/TrackerTest.kt`, `core/src/test/kotlin/com/gcgtracker/core/game/SessionTrackingTest.kt`

**Interfaces:**
- Produces (`@Serializable` where noted):
  - `data class Pt(val x: Float, val y: Float)` (@Serializable)
  - `data class ZoneRect(val left: Float, val top: Float, val right: Float, val bottom: Float)` (@Serializable, normalized table coordinates) with `fun contains(p: Pt): Boolean`.
  - `data class TableSetup(val corners: List<Pt>, val zoneA: ZoneRect, val zoneB: ZoneRect, val tableAspect: Float)` (@Serializable). `corners` are 4 image-pixel points in the order top-left, top-right, bottom-right, bottom-left as seen in the camera image. `tableAspect` = width/height of the corrected view.
  - `data class Detection(val center: Pt, val longSide: Float, val shortSide: Float, val longAxisDeg: Float)` in normalized table coordinates (`longAxisDeg` 0 = vertical/toward the players, 90 = horizontal).
  - `data class TrackerConfig(val confirmFrames: Int = 3, val graceMs: Long = 3000, val restFrames: Int = 3, val matchFactor: Float = 0.6f, val relinkFactor: Float = 1.5f)`
  - `sealed interface TrackEvent { Appeared(id, side, center, rested, longSide); Moved(id, center); RestedChanged(id, rested); Lost(id) }`
  - `class Tracker(setup: TableSetup, cfg: TrackerConfig = TrackerConfig()) { fun update(dets: List<Detection>, nowMs: Long): List<TrackEvent> }`
  - `GameSession.setSetup(setup: TableSetup)` and `GameSession.onDetections(dets: List<Detection>, nowMs: Long)`.

Tracker algorithm (decided here):
- Drop detections outside both zones.
- Greedily match detections to live tracks by ascending center distance. A match must be < `matchFactor × track.longSide`, and each track and detection is used at most once.
- An unmatched detection starts a tentative track. It becomes `Appeared` after `confirmFrames` consecutive matched frames. A track that goes unseen before confirmation is discarded.
- A confirmed track unseen for > `graceMs` emits `Lost`. A track seen again within grace keeps its id and silently continues.
- Position is smoothed with an EMA, α = 0.5, and `Moved` is emitted when the move is > 0.01.
- Rested = `longAxisDeg` in 45°..135°. It flips only after `restFrames` consistent frames.
- The side comes from the zone that contains the center at confirmation.

Session behavior:
- `Appeared` adds a `TableCard`. If it is within `relinkFactor × longSide` of a LOST or HIDDEN card, it gets `suggestedLink` = that card. If it is within that distance of a RESTORING card, it is linked automatically, taking that card's stats and dropping the RESTORING card.
- `Lost` on an unidentified or ignored card deletes it silently. On an identified card, it sets status LOST.
- `Moved` and `RestedChanged` update position and `detectedRested`.
- Tracker changes are not logged and are not undoable.

- [ ] **Step 1: Write the failing tests.** Use a helper `det(x, y, deg = 0f)` with longSide 0.08, shortSide 0.057, and frames 100 ms apart.

```kotlin
@Test fun confirmsAfterThreeFrames()          // 2 frames → no events; 3rd → one Appeared(side=A) for y=.8
@Test fun outsideZonesIgnored()               // det in neither zone for 10 frames → no events
@Test fun handSweepCausesNoLossOrGhosts()     // 3 confirmed cards; 20 frames (2 s) with no dets plus 2 frames of a spurious det → no Lost, no Appeared; then cards back → only Moved/no events, same ids
@Test fun lostAfterGrace()                    // confirmed, then no dets for 3100 ms → Lost(id)
@Test fun adjacentCardsKeepIdentity()         // two cards at x=.40 and x=.47 (≈1.2 short sides apart) both move +0.02 per frame for 10 frames → each id's final x ≈ start + .2
@Test fun restedNeedsStableFrames()           // deg 90 for 2 frames → no RestedChanged; 3rd → RestedChanged(true)
@Test fun pilotTuckedUnderKeepsTrack()        // same center, longSide grows 0.08→0.088 and shortSide 0.057→0.064 → no Lost/Appeared
// SessionTrackingTest
@Test fun lostIdentifiedCardPromptsInsteadOfDeleting()   // identify, grace passes → status LOST, card still in view
@Test fun lostUnknownCardDisappears()
@Test fun newCardNearLostGetsSuggestion()     // lost Zaku at (.5,.8); new card appears at (.52,.8) → suggestedLink == zaku id
@Test fun linkLostMovesStats()                // LinkLost(new, old) → new has Zaku + damage, old gone
```

- [ ] **Step 2: Run them and watch them fail.** `./gradlew :core:test --tests '*Track*'`. Expected: FAIL.
- [ ] **Step 3: Implement `Tracker` and the session wiring** as described above.
- [ ] **Step 4: Run the tests until they pass.** `./gradlew :core:test`. Expected: all PASS.
- [ ] **Step 5: Commit.** `git commit -am "feat(core): card tracker with grace period, rested detection and relink suggestions"`

### Task 6: Save and restore

**Files:**
- Create: `core/src/main/kotlin/com/gcgtracker/core/persist/SavedGame.kt`
- Modify: `GameSession.kt` (add `save()` / `restore()` / `changes`)
- Test: `core/src/test/kotlin/com/gcgtracker/core/game/GameSessionRestoreTest.kt`

**Interfaces:**
- Produces:
  - `@Serializable data class SavedGame(val sideNames: Map<Side,String>, val turn: Side, val turnNumber: Int, val cards: List<TableCard>, val log: List<LogEntry>)`. It keeps only identified, non-ignored cards.
  - `GameSession.save(): SavedGame` and `GameSession.restore(s: SavedGame, nowMs: Long)`. Restore sets every card to status RESTORING. Any RESTORING card not re-linked within 10 000 ms becomes LOST on the next `onDetections` call.
  - `object SavedGameJson { fun encode(s: SavedGame): String; fun decode(s: String): SavedGame }`

- [ ] **Step 1: Write the failing tests.** `roundTripJson()`, `restoredCardRelinksToDetectionAtSamePlace()` (card at (.3,.8) restored; detection at (.31,.8) confirmed → the visible card has the stats and the RESTORING entry is gone), and `unrelinkedBecomesLostAfter10s()`.
- [ ] **Step 2: Run them and watch them fail.** `./gradlew :core:test --tests '*Restore*'`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run the tests until they pass.** Expected: PASS.
- [ ] **Step 5: Commit.** `git commit -am "feat(core): save and restore game with automatic relink"`

### Task 7: Perspective correction and card detection (OpenCV)

**Files:**
- Create: `vision/src/main/kotlin/com/gcgtracker/vision/{Homography.kt,CardDetector.kt}`
- Test: `vision/src/test/kotlin/com/gcgtracker/vision/{HomographyTest.kt,CardDetectorTest.kt,SyntheticTable.kt}`

**Interfaces:**
- Consumes: `Pt`, `TableSetup`, `Detection` (Task 5).
- Produces:
  - `class Homography(setup: TableSetup, warpWidth: Int = 1600)`. `val warpHeight = (warpWidth / setup.tableAspect).roundToInt()`. It provides `fun imageToTable(p: Pt): Pt` (normalized), `fun tableToImage(p: Pt): Pt` (image px) and `fun warp(src: Mat, dst: Mat)`.
  - `fun estimateTableAspect(corners: List<Pt>): Float` (mean top/bottom length ÷ mean left/right length, multiplied by 1.4 to undo the foreshortening of a 45° view; the user can adjust it on the setup screen).
  - `data class DetectorConfig(val minAreaFrac: Float = 0.003f, val maxAreaFrac: Float = 0.05f, val minRatio: Float = 0.58f, val maxRatio: Float = 0.86f, val minFill: Float = 0.80f, val canny1: Double = 50.0, val canny2: Double = 150.0)`
  - `class CardDetector(setup: TableSetup, cfg: DetectorConfig = DetectorConfig()) { fun detect(frameRgba: Mat): List<Detection> }`
  - `object OpenCvLoader { fun loadForJvm() }` in the test sources, calling `nu.pattern.OpenCV.loadLocally()`.

Pipeline:
1. Warp to the table view.
2. Grayscale, then GaussianBlur 5×5.
3. Canny(canny1, canny2), then dilate with a 3×3 kernel once.
4. `findContours(RETR_EXTERNAL)`.
5. Per contour, compute `minAreaRect`. Keep it if area/warpArea is in [minAreaFrac, maxAreaFrac], short/long is in [minRatio, maxRatio], and contourArea/rectArea ≥ minFill.
6. Convert to a normalized `Detection`. The long-axis angle is measured from the vertical and folded into 0..180.

- [ ] **Step 1: Write the synthetic table generator** (test source). `SyntheticTable.render(cards: List<SynthCard>, corners: List<Pt>, imgW = 1920, imgH = 1440, noise = 8.0): Mat` draws a dark green table with Gaussian noise. Each `SynthCard(x, y, deg, overlap: Boolean = false)` is a light card-ratio rectangle with a dark art box, drawn in top-down space. When `overlap` is set, a second card is offset 6% upward underneath. The whole table is then perspective-warped into the given image corners. The default corners simulate 45°: `(560,300),(1360,300),(1800,1300),(120,1300)`.
- [ ] **Step 2: Write the failing tests.**

```kotlin
@Test fun homographyRoundTrip()          // tableToImage(imageToTable(p)) ≈ p within 0.5 px for 4 points
@Test fun detectsUprightAndRestedCards() // 4 cards: (.3,.8,0),(.6,.8,90),(.4,.2,0),(.7,.2,0) → 4 detections, centers within .02, rested ones have longAxisDeg in 60..120
@Test fun farSideCardsDetected()         // 3 cards at y=.1 → 3 detections
@Test fun pilotOverlapStillOneDetection()// SynthCard(.5,.7,0,overlap=true) → exactly 1 detection within .04 of (.5,.7)
@Test fun noCardsNoDetections()          // empty table with noise → 0 detections
```

- [ ] **Step 3: Run them and watch them fail.** `./gradlew :vision:test`. Expected: FAIL.
- [ ] **Step 4: Implement `Homography` and `CardDetector`.**
- [ ] **Step 5: Run the tests until they pass.** Expected: PASS. If `pilotOverlapStillOneDetection` produces 2 detections, merge detections whose centers are within 0.5 × longSide, keeping the larger one.
- [ ] **Step 6: Commit.** `git commit -am "feat(vision): perspective correction and OpenCV card detection"`

### Task 8: Table server (HTTP + WebSocket)

**Files:**
- Create: `server/src/main/kotlin/com/gcgtracker/server/{Protocol.kt,TableServer.kt,DevMain.kt}`
- Test: `server/src/test/kotlin/com/gcgtracker/server/TableServerTest.kt` (`ktor-server-test-host`, `ktor-client-websockets`)

**Interfaces:**
- Consumes: `GameSession`, `GameView`, `Command`, `CardDb`, `CardKind`, `CardKinds`.
- Produces:
  - `@Serializable sealed interface ClientMessage { @SerialName("hello") Hello(val name: String); @SerialName("command") Cmd(val command: Command) }`
  - `@Serializable sealed interface ServerMessage { @SerialName("state") State(val state: GameView); @SerialName("error") Error(val message: String) }`
  - `fun Application.tableModule(session: GameSession, cardDb: CardDb)` with these routes:
    - `GET /` → `web/index.html`, static `web/*` from resources.
    - `GET /api/cards?q=&kinds=UNIT,BASE` (default kinds = `CardKinds.TABLE`) → `List<CardDef>` (≤ 20).
    - `GET /api/state` → `GameView`.
    - `WS /ws`: on connect, send `State`, then send `State` on every `session.view` change (conflated). `Hello` sets the author name (default `"Phone"`). `Cmd` calls `session.apply(cmd, name)`, and a failure sends `Error`.
  - `class TableServer(session: GameSession, cardDb: CardDb, preferredPort: Int = 8080) { fun start(): Int; fun stop() }`. It binds 0.0.0.0 and tries 8080..8090, returning the bound port.
  - `DevMain.kt` `main()`: loads the bundled db, seeds a demo table (A: Gundam with 1 damage and Amuro paired, EX Base, one unknown card; B: Zaku II rested, Char's Zaku II +1 AP this turn, EX Base, one LOST Zaku), and starts on `PORT` env or 8080. It runs via `./gradlew :server:run`.

- [ ] **Step 1: Write the failing tests.**

```kotlin
@Test fun servesPhonePage()            // GET / → 200, body contains "<title>GCG Table Tracker</title>"
@Test fun cardSearch()                 // GET /api/cards?q=gundam → 200, first name contains "Gundam"
@Test fun wsSendsStateOnConnect()      // first frame decodes to ServerMessage.State
@Test fun wsCommandAppliesAndBroadcasts() // client1 Hello("P2") + Cmd(Damage(id,1)); client2 receives State whose log[0].who == "P2"
@Test fun concurrentEditsBothApply()   // two clients each send Damage(id,1) at the same time → eventual state damage == 2
@Test fun badCommandReturnsError()     // Damage(999,1) → ServerMessage.Error
```

- [ ] **Step 2: Run them and watch them fail.** `./gradlew :server:test`. Expected: FAIL.
- [ ] **Step 3: Implement** with a shared `Json { classDiscriminator = "type"; ignoreUnknownKeys = true; encodeDefaults = true }` in `Protocol.kt`.
- [ ] **Step 4: Run the tests until they pass.** Expected: PASS.
- [ ] **Step 5: Commit.** `git commit -am "feat(server): Ktor table server with live WebSocket sync"`

### Task 9: Phone page

**Files:**
- Create: `server/src/main/resources/web/{index.html,app.js,style.css}` (no build step, no frameworks, ES modules)
- Test: `web-tests/phone.spec.mjs` (plain Node script with a minimal in-file `test(name, fn)` runner and `import { chromium } from 'playwright'`; run with `node web-tests/phone.spec.mjs`; it builds once with `./gradlew :server:installDist` and starts/stops `server/build/install/server/bin/server` itself with `PORT=8099`)

**Interfaces:**
- Consumes: the `/ws`, `/api/cards` and `/api/state` protocol from Task 8. All numbers shown come from `CardView.stats`. The page never recomputes stats.
- Produces these `data-testid`s for the tests and the tablet-parity review: `seat-A`, `seat-B`, `seat-spectator`, `name-input`, `turn`, `end-turn`, `undo`, `log`, `side-own`, `side-opp`, `card-<trackId>`, `prompt-<trackId>` (with buttons `removed`, `keep`), `edit-panel`, `search`, `result-<cardId>`, `dmg-plus`, `dmg-minus`, `buff-ap-plus`, `buff-ap-minus`, `buff-hp-plus`, `buff-hp-minus`, `buff-permanent` (toggle), `pilot-search`, `pilot-remove`, `rested-auto`, `rested-on`, `rested-off`, `custom`, `ignore`, `link-suggest`, `reconnecting`.

Behavior:
- **First visit:** seat picker plus a name field (default "Player A"/"Player B"/"Spectator"), stored in `localStorage`.
- **Card order:** your side goes at the bottom and the opponent's at the top. A spectator sees A at the bottom. Within a side, cards are ordered by `x` ascending, or by `x` descending when your seat is B.
- **Card row:** name, `AP n`, `HP h/max`, green when the trend is > 0 and red when < 0, a damage badge, ⟲ when rested, the pilot name, "Destroyed?" when destroyed, and "Unknown card ?" when unidentified. HIDDEN cards are shown greyed.
- **Prompts:** a banner per LOST card reading "<name> removed?" with **Removed** / **Still here**.
- **Edit panel:** the same controls as the tablet (Task 11). Unidentified cards show the `link-suggest` button first when `suggestedLink` is set, then search (debounced 200 ms), **Custom card** and **Ignore**.
- **Connection loss:** a WebSocket close shows `reconnecting` and retries at 1 s, 2 s, 4 s, then 5 s steadily. The page re-sends `Hello` on reconnect and never re-sends commands.
- **Layout:** works at 360 px wide and up, with tap targets ≥ 44 px. Dark theme, since it sits next to a playmat.

- [ ] **Step 1: Write the failing Playwright tests**, using two browser contexts (phone A, phone B, viewport 390×844):

```js
test('picks seat and shows own side at bottom')   // A context: own section contains Gundam card; opp section contains Zaku II
test('damage from one phone shows on the other')  // A taps Gundam → dmg-plus; B sees Gundam HP decrease by 1 and log "Player A: Gundam −1 HP"
test('identify unknown card via search')          // tap unknown → search "zaku" → result → card shows name and AP/HP
test('end turn clears this-turn buff')            // Char's Zaku AP shows +1 (green); end-turn → back to base, turn indicator flips
test('lost prompt removed')                       // prompt for lost Zaku → removed → prompt and card gone; undo → card back (greyed)
test('reconnects after server restart')           // kill server, page shows reconnecting; restart; reconnecting hides, cards render
```

- [ ] **Step 2: Run them and watch them fail.** `node web-tests/phone.spec.mjs`. Expected: failures (page missing).
- [ ] **Step 3: Implement the page.**
- [ ] **Step 4: Run the tests until they pass.** Expected: all 6 pass. Take one 390×844 screenshot of the main view (deviceScaleFactor 1) and check the layout by eye.
- [ ] **Step 5: Commit.** `git commit -am "feat(web): phone page with live stats and editing"`

### Task 10: Android app — camera pipeline, setup flow, persistence

**Files:**
- Create: `app/src/main/java/com/gcgtracker/app/{GcgApp.kt,AppGraph.kt}`, `camera/{CameraPipeline.kt,FrameConverter.kt}`, `setup/{SetupScreen.kt,SetupStore.kt}`, `persist/GameStore.kt`, `net/LocalAddress.kt`
- Modify: `MainActivity.kt`, `AndroidManifest.xml` (CAMERA, INTERNET, ACCESS_NETWORK_STATE, ACCESS_WIFI_STATE; `android:usesCleartextTraffic` not needed since the tablet serves rather than fetches)
- Test: `app/src/test/java/com/gcgtracker/app/LocalAddressTest.kt`

**Interfaces:**
- Consumes: `CardDb.loadBundled()`, `GameSession` (+ `setSetup`, `onDetections`, `save`, `restore`), `TableServer`, `Homography`, `CardDetector`, `TableSetup`, `estimateTableAspect`, `SavedGameJson`.
- Produces:
  - `object AppGraph { lateinit var cardDb: CardDb; lateinit var session: GameSession; lateinit var server: TableServer; var port: Int; lateinit var setupStore: SetupStore; lateinit var gameStore: GameStore; fun init(ctx: Context) }`. It is called from `GcgApp.onCreate`. It calls `OpenCVLoader.initLocal()`, loads the db, restores the saved game, starts the server and the debounced autosave (500 ms after each `view` change).
  - `class CameraPipeline(ctx, lifecycleOwner, previewView: PreviewView, onFrame: (rgba: Mat, nowMs: Long) -> Unit)`. It binds a CameraX `Preview` + `ImageAnalysis` (back camera, 4:3, target 1920×1440, `STRATEGY_KEEP_ONLY_LATEST`, `OUTPUT_IMAGE_FORMAT_RGBA_8888`, rotation applied) in one `UseCaseGroup` with the PreviewView's `ViewPort`. It exposes `val imageToView: StateFlow<Matrix?>`, built from `CoordinateTransform(ImageProxyTransformFactory, previewView.outputTransform)`, and `fun latestFrameBitmap(): Bitmap?` for setup.
  - `class SetupStore(ctx) { fun load(): TableSetup?; fun save(s: TableSetup) }` (JSON in `filesDir/setup.json`). `class GameStore(ctx)` does the same with `game.json`.
  - `object LocalAddress { fun pick(addrs: List<Pair<String /*iface*/, String /*ipv4*/>>): String? }`. Prefers `wlan*`, then `ap*`/`swlan*` (hotspot), then any site-local address, and excludes loopback. `fun current(): String?` lists real interfaces.
  - `@Composable fun SetupScreen(onDone: () -> Unit)` has three steps:
    1. **Corners:** live preview with 4 draggable corner handles (defaults inset 15%) and the hint "Drag the corners to the four corners of the play area".
    2. **Areas:** the warped still from the latest frame, with two draggable/resizable boxes labelled with the side names. A defaults to the lower half inset by 3%, B to the upper half. A slider adjusts table aspect.
    3. **Names:** two text fields, Player A and Player B.
    "Save" stores the setup, calls `session.setSetup`, then `onDone`.
  - `MainActivity` requests the camera permission. With no saved setup it goes to `SetupScreen`, otherwise to `TableScreen` (Task 11; until then a placeholder). The frame callback runs `CardDetector.detect` then `session.onDetections` on the analysis thread.

- [ ] **Step 1: Write the failing test.** `LocalAddressTest`: `pick(listOf("lo" to "127.0.0.1", "rmnet0" to "10.1.2.3", "wlan0" to "192.168.1.20")) == "192.168.1.20"`, the hotspot-only list `("ap0" to "192.168.43.1")` gives that address, and loopback-only gives `null`.
- [ ] **Step 2: Run it and watch it fail.** `./gradlew :app:testDebugUnitTest`. Expected: FAIL.
- [ ] **Step 3: Implement everything listed above.**
- [ ] **Step 4: Verify.** `./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug`. Expected: tests pass, APK builds, and lint has no errors (warnings OK).
- [ ] **Step 5: Commit.** `git commit -am "feat(app): camera pipeline, table setup flow and autosave"`

### Task 11: Android app — table screen, overlay, edit sheet, join QR

**Files:**
- Create: `app/src/main/java/com/gcgtracker/app/table/{TableScreen.kt,OverlayMapper.kt,EditSheet.kt,JoinDialog.kt}`
- Modify: `MainActivity.kt` (route to `TableScreen`)
- Test: `app/src/test/java/com/gcgtracker/app/table/OverlayMapperTest.kt`

**Interfaces:**
- Consumes: `AppGraph`, `CameraPipeline.imageToView`, `Homography.tableToImage`, `GameView`, `CardView`, `Command`, `CardDb.search`, `CardKinds`, `LocalAddress.current()`, `AppGraph.port`.
- Produces:
  - `class OverlayMapper(tableToImage: (Pt) -> Pt, imageToView: (Pt) -> Pt) { fun toView(p: Pt): Pt; fun hitTest(viewPt: Pt, cards: List<CardView>, radiusPx: Float = 60f): Int? }`. `hitTest` returns the trackId of the nearest visible card center within the radius.
  - `@Composable fun TableScreen(onOpenSetup: () -> Unit)`:
    - Full-screen `PreviewView` with a Compose `Canvas` overlay. Each VISIBLE card gets a chip 24 dp above its center reading `AP 4 · HP 3/5` (green/red per trend, a damage dot, ⟲ when rested, a red "Destroyed?" outline when destroyed) or `?` when unidentified. HIDDEN and LOST cards are not drawn on the video.
    - Top bar: turn indicator (`Turn 3 · <side name>`), **End Turn**, **Undo** (disabled when `!canUndo`), **Log** (side drawer, last 50), **Join** (opens `JoinDialog`), **Setup**, and **New Game** (with a confirm dialog).
    - Prompt banners for LOST cards with **Removed** / **Still here**, the same as the phone page.
    - `FLAG_KEEP_SCREEN_ON` while shown.
  - `@Composable fun EditSheet(card: CardView, onCommand: (Command) -> Unit, onDismiss: () -> Unit)` (ModalBottomSheet):
    - Unidentified: the link suggestion first, then a search field with results (`CardKinds.TABLE`), **Custom card** (name, AP, HP, unit/base) and **Ignore**.
    - Identified: header with name and current AP/HP; Damage −/+; Pilot (search `CardKinds.PILOTS`, remove; hidden for bases); Buff AP ± / HP ± with a "This turn / Permanent" toggle; Rested Auto/Active/Rested (hidden for bases); **Change card**; **Remove**.
    Every tablet command uses author `"Tablet"`.
  - `@Composable fun JoinDialog(url: String)`: a QR (ZXing `QRCodeWriter`, 512 px) and the URL in large text, or "Connect the tablet to Wi-Fi" when the address is null.

- [ ] **Step 1: Write the failing tests.** `OverlayMapperTest.composesTransforms()` (with identity table→image ×2 and image→view +10, (1,1) maps to (12,12)), `hitTestPicksNearestWithinRadius()` and `hitTestIgnoresHiddenCards()`.
- [ ] **Step 2: Run them and watch them fail.** `./gradlew :app:testDebugUnitTest`. Expected: FAIL.
- [ ] **Step 3: Implement everything listed above.**
- [ ] **Step 4: Verify.** `./gradlew test :app:assembleDebug :app:lintDebug`. Expected: all tests pass, APK builds, and lint has no errors.
- [ ] **Step 5: Commit.** `git commit -am "feat(app): live stat overlay, edit sheet and phone join QR"`

### Task 12: CI build, user guide, deliver APK

**Files:**
- Create: `.github/workflows/android.yml`, `README.md`

**Interfaces:**
- Consumes: Gradle tasks from Tasks 1–11, `tools/tests`, `web-tests/phone.spec.mjs`.
- Produces: a GitHub Actions workflow and the user-facing README.
  - The workflow runs on every push. It uses JDK 21 (`actions/setup-java@v4`, temurin) and `android-actions/setup-android@v3`. It runs `python3 -m unittest discover -s tools/tests` and `./gradlew test :app:assembleDebug`, then uploads `app-debug.apk` as an artifact. On pushes to `main` it also creates or updates a release tagged `latest` with the APK attached (`softprops/action-gh-release@v2`, `permissions: contents: write`).
  - README sections: what it does; installing the APK on the tablet (allow installs from this source); first-time setup (stand position, corners, areas, names); during a game (tap "?" cards, editing, End Turn, Undo, removed prompts); phones (same Wi-Fi, scan the QR); troubleshooting (cards not detected: use a plain mat, brighten the room, redo setup; phones can't connect: same Wi-Fi, guest networks often block devices from seeing each other, so use a phone hotspot); updating the card list (`python3 tools/fetch_cards.py`).

- [ ] **Step 1: Write the workflow and README.**
- [ ] **Step 2: Run the full local verification.** `python3 -m unittest discover -s tools/tests && ./gradlew clean test :app:assembleDebug && node web-tests/phone.spec.mjs`. Expected: everything passes and the APK exists.
- [ ] **Step 3: Commit and push.** `git add -A && git commit -m "ci: build APK on push; add user guide" && git push`. Then check the workflow run via `gh api repos/jeekkkiiii/tcg/actions/runs?branch=<branch>` until it finishes with `conclusion: success`.
- [ ] **Step 4: Deliver.** Copy the APK to `GCG-Table-Tracker.apk` in the repo root (gitignored by `*.apk`) and send it to the user with SendUserFile (`display: attach`), with a short caption on how to install it.
