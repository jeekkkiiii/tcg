# GCG Table Tracker

An Android tablet app for Gundam Card Game players. Put the tablet on a stand so its camera looks at the table. It spots the cards in play, keeps track of damage, pilots and buffs, and lets both players see and edit the game from their own phones.

The video never leaves the tablet. The card list covers the English cards (1,050 entries, from the official site).

## What you need

- An Android tablet (Android 8 or newer) with a camera
- A stand that holds the tablet steady
- Two phones on the same Wi-Fi network as the tablet

## Installing the app

1. On the tablet, open the latest release of this project on GitHub and download **GCG-Table-Tracker.apk**.
2. Open the downloaded file.
3. If Android says it can't install from this source, tap **Settings** and switch on **Install unknown apps** for the browser (or Files app) you used. Go back and tap **Install**.
4. Open **GCG Table Tracker** and allow camera access when asked.

To update later, download and open the new file the same way. It installs over the old one.

## First-time setup

1. Set the tablet on its stand at one side of the table, tilted about 45 degrees down, in landscape (wide) orientation. The app stays in landscape.
2. Choose **Where is the tablet?**: **Behind a player** if it stands behind one player's side looking across the table, or **End of the table** if it stands at the short end, between the two players, so one player is on its left and the other on its right.
3. Drag the four corner handles onto the four corners of your play area.
4. Next, draw a box around each player's battle area and base: drag a box to move it, drag its corners to resize it, then tap **Next**. Behind a player, Player A is the side nearest the tablet and Player B is across the table. At the end of the table, pick which player is on the left (the boxes reset to a left half and a right half when you change this or the tablet position).
5. Give each side a name, then tap Save.

You only need to do this again if the tablet or stand moves. If the camera view changes, the app shows "Camera view changed — redo setup". If the tablet rotates 90°, the app asks you to redo setup; if it's flipped upside down, redo setup yourself.

For good card detection:

- Use a plain, dark mat that contrasts with the card borders.
- Keep the lighting even and avoid glare on the cards. Sleeves are fine.

## During a game

- **Unknown cards:** a card the app sees but can't name shows as "?". Tap it and type part of its name, then pick it from the list. Use **Custom card** for a card that isn't listed, or **Ignore** for a stray card that isn't part of the game.
- **Editing a card:** tap a card to open its panel. You can change damage with − and +, pair a pilot, add buffs (**This turn** or **Permanent**), set it to Auto, Active or Rested, change which card it is, or remove it.
- **End Turn:** tap it when your turn finishes. Buffs marked "this turn" clear; permanent ones stay.
- **Undo:** reverses the most recent change made by anyone, on the tablet or a phone. **Log** lists everything that has happened.
- **Moving cards:** slide or lift cards as you normally would. If you pick a card up and put it back down close to where it was within about 3 seconds, the app knows it's the same card and keeps its stats.
- **"Removed?" prompts:** when a card is out of view for more than about 3 seconds, the app asks "<card> removed?". Its stats are kept until you answer. Tap **Removed** if it left play, or **Still here** if it's only covered (for example, by another card). If the app has spotted a new, unnamed card where the missing one was, the prompt also shows **It's this card**: tap it to move the stats onto that card. The new card's panel offers the same choice ("Same as lost …?").
- **New Game:** starts a fresh game after you confirm.

The game saves itself and comes back where you left it if the app is closed or the tablet restarts.

## Phones

1. Make sure the phone is on the same Wi-Fi as the tablet.
2. On the tablet, tap **Join**. It shows a QR code and a web address.
3. Scan the QR code with the phone's camera (or type the address into the phone's browser).
4. Pick your seat and enter your name.

Any phone can edit any card, so both players can fix mistakes.

## Troubleshooting

**Cards aren't detected.** Use a plain mat, brighten the room, cut glare, and redo setup (tap **Setup** in the top bar) if the stand has moved.

**Phones can't connect.** Check that the phone and tablet are on the same Wi-Fi. Guest networks often stop devices from seeing each other. If you can't get around that, turn on a phone's hotspot and connect the tablet and the other phone to it.

**"Camera view changed — redo setup".** The tablet or stand has moved or rotated. Tap **Setup** on the banner or in the top bar and go through setup again.

## Sending a snapshot for tuning

If cards aren't detected, a real camera frame helps tune the detector.

1. Put cards face up on the table as in a game, including a few dark ones.
2. On the tablet, tap **Log** and then **Snapshot** (under "Debug"). A message shows the address to open.
3. On a phone on the same Wi-Fi, open `http://<tablet address>/debug` (for example `http://192.168.1.20:8080/debug`).
4. Download both files, `snapshot.png` and `setup.json`, and send them.

In the same place, **Show detections** outlines what the detector sees in thin cyan on the tablet's video.

## Updating the card list

```
python3 tools/fetch_cards.py
```

Then rebuild the app (see below) and install the new APK.

## For developers

Modules: `core` (game state and rules), `vision` (card detection with OpenCV), `server` (embedded web server and the phone page in `server/src/main/resources/web`), `app` (the Android app).

Requirements: JDK 21 and the Android SDK (platform 37.2, build-tools 37.0.0).

```
python3 -m unittest discover -s tools/tests      # card tool tests
./gradlew test :app:assembleDebug                # unit tests and APK
node web-tests/phone.spec.mjs                    # phone page tests (needs playwright)
./gradlew :server:run                            # dev server with demo data
```

The dev server is at http://localhost:8080. The debug APK is at `app/build/outputs/apk/debug/app-debug.apk`. A committed debug keystore (`app/debug.keystore`) means local and CI builds install over each other.

GitHub Actions builds and tests every push. Pushes to `main` publish the APK to the `latest` release.
