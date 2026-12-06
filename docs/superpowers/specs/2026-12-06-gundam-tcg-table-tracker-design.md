# Gundam TCG Table Tracker — Design

Date: 2026-12-06
Status: draft, reviewed, awaiting approval

## Intent

During an in-person Gundam Card Game match, nobody should have to keep AP and HP
in their head. A Samsung Android tablet sits on a stand over the table, its
camera watching every card in play for both players. The tablet shows the live
camera feed with each card's current AP and HP floating over it. It also hosts
its own small server, so both players (and spectators) can open a web page on
their phones, see the same live stats, and change them, without leaning over the
tablet.

Success: a full game is played where every unit's and base's current AP/HP is
always correct on every screen, and the only time anyone touches the tablet is to
start the game.

## Goals

- Detect cards on the table from an overhead camera and follow each one as it
  moves, including when it is rested (turned sideways).
- Attach stats to each detected card once a player identifies it.
- Show current AP/HP over each card on the tablet's live camera view.
- Serve a web page to phones on the same Wi-Fi showing the same live state.
- Let the tablet and any phone edit stats, with changes appearing on every screen
  immediately.

## Non-goals (v1)

- Automatic card recognition from the art. Possible later as a "suggested
  match" the player confirms with one tap.
- Reading the printed card number (too small from overhead).
- Tracking shields, resources, hand size or deck count.
- Enforcing rules, resolving effects or deciding combat outcomes. The app
  shows numbers; players play the game.
- Streaming camera video to phones. Phones get a stats view, not video.
- Online play, accounts or logins, Play Store distribution, a native phone app.
  The phone page works in any phone browser, iPhone included.

## Anti-goals (failure even if it "works")

- Stats silently ending up on the wrong card.
- A hand passing over the table wiping a card's stats.
- Setup before a game taking longer than shuffling up.
- Needing the internet during a game. Only the local Wi-Fi is needed.

## Decided with the user

1. **Physical setup:** the tablet is on a stand at one side of the table, tilted
   about 45° downward, viewing the whole play area for both players. Its screen
   faces the player on that side.
2. **The tablet hosts the server;** phones connect through a browser.
3. **Identification is tap-to-identify:** the app outlines each new card with a
   "?" badge, a player taps it and types part of the name, picks the card, and
   stats fill in from a built-in card database.
4. **Phones can edit too,** not just view.
5. **Stat model** (below) confirmed, including: damage stays on a unit across
   turns; "this turn" buffs are cleared by an **End Turn** button.
6. **Approach 1:** native Android app with a separate web page for phones (see
   Approaches).
7. **Only cards inside two tracked areas are tracked:** at setup, a box is drawn
   around each player's battle area and base. Resources, shields, decks, trash
   and briefly played commands sit outside these and are ignored. A stray card
   inside a box can be dismissed with **Ignore**.
8. **Pilots are not tracked on camera.** They're physically tucked under the unit;
   pairing is done in the unit's edit panel only. The unit must stay tracked when
   its outline changes because a pilot slides under it.
9. **Cards are English.** The database covers every released English set plus
   tokens (EX Base, unit tokens).

## Approaches considered

1. **Native Android app, plus a web page for phones (chosen).** The tablet does
   camera, detection and tracking natively, draws the stat overlay over the live
   video, and runs the server that serves the phone page. The overlay stays
   smooth while cards move. The cost is two edit UIs to keep consistent: native
   on the tablet, web on the phones.
2. **Native Android shell, one web UI everywhere.** The native side only does
   camera, tracking and the server, and even the tablet's UI is the web page
   drawn over the camera. One UI to maintain, but the overlay can visibly lag
   behind moving cards. Rejected because the tablet is looked at most while cards
   are moving.
3. **No app: Termux plus a browser page.** Nothing to sideload, but someone has
   to start a server by hand every game, and a browser camera page can't cleanly
   host its own server. Dropped.

## The design

### Game state and stat model

The game state is authoritative on the tablet. Each tracked card has:

| Field | Notes |
|---|---|
| Track id | Stable while the card stays on the table |
| Side | Player A or Player B, from which half of the table it is in |
| Card | Reference into the card database, or a custom card, or none if not yet identified |
| Base AP / HP | From the database, or typed in for a custom card |
| Paired pilot | Unit only. A pilot card, or a command card with the Pilot ability. Its AP/HP bonus is added |
| Damage | Integer ≥ 0, stays until the card leaves play |
| Turn buffs | ±AP / ±HP, cleared on End Turn |
| Permanent buffs | ±AP / ±HP, kept until the card leaves |
| Rested | Detected from rotation; can be overridden by hand |

- Current AP = base AP + pilot AP + permanent AP + turn AP (shown floored at 0).
- Max HP = base HP + pilot HP + permanent HP + turn HP.
- Current HP = max HP − damage. At 0 or below the card is highlighted
  "Destroyed?". It is not removed automatically.
- **Bases** have HP, damage and buffs but no pilot and no AP display. They're
  not marked rested. The EX Base token (0 AP / 3 HP) is in the database so it
  can be identified like any card.
- **Tokens and unlisted cards:** "Custom card" lets a player type a name, AP and
  HP.
- **End Turn** (on every screen) clears turn buffs on all cards on both sides and
  flips the "whose turn" indicator.
- **New Game** clears everything.

### Detection and tracking (tablet)

- **Setup (once per session, must stay quick):**
  1. The player taps the four corners of the play area on the camera view. The
     app uses these to correct the 45° perspective into a straight-down
     ("top-down") view of the table. All detection, rotation and left-to-right
     ordering work in that corrected view.
  2. On the corrected view, the player drags one box around each player's battle
     area and base. The box nearest the tablet defaults to Player A. Each side can
     be named.
  3. Setup is saved and reused next time; redoing it is only needed if the stand
     or table moves.
- Uses the back camera at the highest resolution that keeps tracking smooth. The
  far side of the table is smaller and more slanted on camera, so it's the weak
  spot for detection and the first thing to tune with real photos.
- Each frame, the app finds card-shaped rectangles inside the two tracked areas,
  using roughly the 63×88 mm card ratio in the corrected view, sleeved or not,
  and their rotation. Anything outside the areas is ignored.
- A pilot tucked under a unit changes that unit's outline (an edge sticking out).
  Tracking has to treat this as the same unit, not lose it or create a new "?"
  card. Pilots never get their own track.
- Detections are matched to existing tracks frame to frame, so a card keeps its
  identity and stats as it moves or rotates.
- Rested/active comes from the card's rotation relative to its owner's side:
  upright is active, sideways is rested.
- **Card leaves view:** a short grace period covers hands passing over. After
  that, every screen shows a non-blocking "Zaku II removed?" prompt with
  **Removed** / **Still here**. Nothing is dropped silently.
- **Re-linking:** if an unidentified card appears where a lost card was, within
  the grace period, it is re-linked automatically. After the grace period, it is
  only offered as a suggestion, never linked silently. If a card moves while out of view, tapping the new
  "?" card offers "Is this Zaku II (lost)?" first.

### Tablet screen

- Full-screen live camera (as the camera sees it, angled) with a label anchored to each card, for example
  `AP 4 · HP 3/5`, with buffed numbers in green, reduced numbers in red, a
  damage marker, and a rested icon. Unidentified cards show "?".
- Tap a card to open the edit panel (identify, damage −/+, pilot, buffs, rested
  override, custom card, remove).
- Always visible: End Turn, whose turn it is, the change log with Undo, and the
  join address for phones as text **and a QR code**.

### Phone page

- Opened from the QR code or address shown on the tablet, for example
  `http://192.168.x.x:8080`. Phones must be on the same Wi-Fi as the tablet. A
  phone hotspot hosted by the tablet or a phone also works.
- On first open the phone picks which side it is sitting on (Player A, Player B or
  Spectator) and can give itself a short name for the log. Its own side is shown
  at the bottom, the opponent's at the top.
- Cards are listed per side in left-to-right table order with the same numbers,
  colors and icons as the tablet. Unidentified cards appear as "Unknown card".
- Tapping a card opens the same edit panel as on the tablet, including
  identifying "?" cards, so phones can do everything except table setup.
- **Any phone can edit any card** (no locking per side). Every change is
  logged on all screens with who made it, for example "P2's phone: Zaku II −2
  HP". **Undo** reverts the most recent change.
- Updates appear live, with no refresh.

### Persistence

The game state is saved on the tablet after every change, so a crash or an
accidental app switch restores the game. Tracks are re-linked to cards found at
the same positions on restart.

## Constraints

- Samsung Android tablet; model and Android version not yet known. Target
  Android 8.0 (API 26) and up unless the device says otherwise.
- The app is sideloaded from an APK. Android asks the user to allow the install
  once.
- **Build environment:** the cloud workspace can't reach Google's Android SDK
  download host, so the APK is built by GitHub Actions on this repository and
  downloaded from there. OpenCV and the other Maven dependencies are reachable.
- **Card database source:** the official English card list is at gundam-gcg.com, which
  this workspace's network currently blocks. Either the host gets allowed here,
  or the card list is fetched by a GitHub Actions job. The custom card option
  always works regardless.
- No access to the real tablet or table from the workspace. Detection is
  developed against photos. The first real test is the user's setup, and photos
  from it will likely be needed to tune detection.
- Detection works best when the cards contrast with the surface under them. A
  busy, card-colored playmat makes it harder.
- The 45° angle means far-side cards are seen at lower resolution and stronger
  slant than near-side ones.

## Left to the builder

Calls already made by the designer (not by the user), for the user to check:
- Back camera, not the front.
- Any phone can edit any card; no per-side locking. Changes are logged with who
  made them, and Undo reverts the most recent change.
- Phones can also identify "?" cards.
- Tablet shows a QR code to join.
- Auto re-link only within the grace period.
- Game state saved after every change.

- Language and libraries. Expected: Kotlin, CameraX, OpenCV, an embedded
  Ktor server with WebSockets, Jetpack Compose for the tablet UI, and plain
  HTML/JS for the phone page served from app assets.
- How detection, tracking and grace periods are tuned, and the exact thresholds.
- How the code is split so that game logic, the server and detection can be
  tested on a normal computer, without a phone. Strongly recommended.
- The message format between tablet and phones, the network port, and the
  storage format.
- Exact layout and visual style of both UIs, within what is described above.
- The card database format and how it's bundled.
