# Sand Clock (Android TV screensaver)

Pixel-art clock scenes for Android TV, built as a low-power screensaver. Each scene shows the
time of day as something that fills up or grows, and resets at midnight:

- **Ant farm**: through the day the ants dig a new tunnel network (one grain every 6 s) and pile
  the soil into an anthill on the surface, in hour-coloured layers. The clock is dug out
  underground; an ant walking the surface is the seconds hand. A few times a day food lands on
  the grass and a trail of foragers carries it down to the pantry until it is gone; the queen
  lives in the deepest chamber with her eggs and nurses, and moves down as the nest grows.
  Rain washes it away before midnight.
- **Ocean**: the sea rises over the day; a whale on the surface is the seconds hand (it crosses
  the screen each minute and spouts at :00). Letters fill once the water reaches their rim,
  changing digits dissolve into bubbles, digits that stay grow coral, and the animals change
  with depth. A whirlpool drains it before midnight.
- **Garden**: a tree grows from a seed to a full canopy over the day; flowers bloom on the
  digits; a ladybug climbing a branch is the seconds hand and a bee visits at :00. Its shadow
  turns like a sundial; the tree blossoms and its fruit (rambutan or mango) ripens by evening,
  some falling, some taken by a squirrel. A bulbul drops in, butterflies work the flowers, a
  snail crosses the grass each hour, some days a cat naps in the shade, mist on some mornings,
  dragonflies after a storm, an owl at dusk; clouds drift over. Autumn strips the tree before
  midnight.
- **Glowing bay**: a beach at night, seen from the dune looking out to sea, with the water full
  of bioluminescent plankton ("blue tears"). The clock sits among the stars. Waves break in a line
  of blue light, roll in and run up the sand glowing. A bloom spreads from the shore over the day;
  a sampan is the seconds hand and casts its net at :00. Only water that is disturbed lights up:
  boats (fishing, speed, ferry, container ship, kayaks, yacht) draw sparkling wakes, dolphins leap
  and streak under water, mantas, turtles and fish show as outlines of light, someone walking the
  waterline leaves glowing footprints, raindrops flash. Cells flash, tire and recover, and are
  brightest after dusk. A line at the top now and then explains what the light is. A whale shark
  (fin and tail above the water) eats the bloom before midnight. It stays night all day, or nothing
  would show.
- **Firefly river**: drifting down a river at night, trees sliding past on both banks. The day is
  the journey: jungle stream, kampungs on stilts (and a footbridge to pass under), the berembang
  and nipah of the tidal river, the sea. Fireflies grow in number; each tree keeps its own beat and
  the banks fall into step, until rain breaks them up. A wandering firefly is the seconds hand and
  at :00 its flash runs down both banks. Otters, crocodile eyes, flying foxes, a sampan of visitors,
  shooting stars. Before midnight the fireflies rise and become stars. Night all day, like the bay.

Settings → **Scenes** picks which scenes to use; one is shown per day, taking turns. While it
is the screensaver, the app keeps lifetime stats and grows
extras that reset every two weeks (barnacles and a calf, a treasure chest, a brood of eggs,
a bird's nest, fossils, a night constellation...).

The stats show up inside the scenes every quarter of an hour: on the banner a plane tows over
the kampung, on a ribbon two birds carry over the garden, on the scroll that unrolls from the
message in a bottle, held up letter by letter by a column of ants, spelled by fireflies over the
river, and traced glowing in the wet sand of the bay until a wave washes it away.

## Build

```bash
./build.sh        # uses Docker; no local Android SDK needed
# -> app/build/outputs/apk/release/app-release.apk
```

### Signing key

Android only installs an update over an app signed with the same key. Builds use
`sandclock.keystore` in the project root if it exists (it is not in the repo). Keep your own copy
safe, or create one once with:

```bash
keytool -genkeypair -keystore sandclock.keystore -storepass YOUR_PASSWORD -keypass YOUR_PASSWORD \
  -alias sandclock -keyalg RSA -keysize 2048 -validity 36500 -dname "CN=Sand Clock"
echo "storePassword=YOUR_PASSWORD" > keystore.properties   # not in git
```

Without it the build is signed with a throwaway debug key, which can't update an install signed
with a different key (uninstall first).

## Releases and updates from the TV

Push a version tag and GitHub builds, signs and publishes the app:

```bash
git tag v1.2 && git push origin v1.2
```

On the TV: Sand Clock settings → **Updates** → ▶ to check, ▶ again to install, then confirm.
Android only installs it if it is signed with the same key, and asks once to allow
"install unknown apps" for Sand Clock.

The release workflow needs two repository secrets (Settings → Secrets and variables → Actions):
`SANDCLOCK_KEYSTORE_B64` (the keystore, base64) and `SANDCLOCK_KEY_PASSWORD` (its password).

The version code is the number of commits, so every build counts as newer. **Never rewrite
`main`'s history** (squash or force-push): the count could go down and the TV would refuse updates.

## Install on the TV

1. On the TV, open **Settings → Device Preferences → About** and click **Build** 7 times. Then turn on **Developer options → USB debugging / Network debugging**.
2. Find the TV's IP address (**Settings → Network**).
3. From this computer:

```bash
adb connect <TV-IP>:5555          # accept the prompt on the TV
adb install -r app/build/outputs/apk/release/app-release.apk
```

## Make it the screensaver

Google TV / Mi TV often hides third-party screensavers in the menu, so set it with adb:

```bash
adb shell settings put secure screensaver_components com.local.sandclock/.SandClockDream
adb shell settings put secure screensaver_enabled 1
adb shell settings put system screen_off_timeout 300000   # start after 5 min idle
```

Let the app re-select itself after firmware updates and lower the Mi TV backlight while it shows (restored when it closes):

```bash
adb shell pm grant com.local.sandclock android.permission.WRITE_SECURE_SETTINGS
adb shell appops set com.local.sandclock WRITE_SETTINGS allow   # lets the app set the screensaver delay
```

Stop the TV from switching itself off after the screensaver starts:

```bash
adb shell settings put secure sleep_timeout -1
adb shell settings put secure attentive_timeout -1        # Android 11+
```

Also turn off any **Auto power off** / **Sleep timer** in the TV's own power settings.

To see it right away, open the app and choose **Run clock now** (any button except volume closes it).

## Settings (open "Sand Clock" from the apps row)

Everything works with ◀ ▶ (no OK button needed); ▶ also opens the action rows.

| Setting | Options |
|---|---|
| Start screensaver after | 1–60 min (the TV's own setting; needs the `appops` grant) |
| Turn TV off after no use | Never, 30 min – 8 h (Android `sleep_timeout`) |
| Off after hours without a button | Off, 4–24 h (Android `attentive_timeout`) |
| Style | Black sand (default: backlight zones under the sand switch fully off), Dark sand (faint grain texture), Glowing sand (lit sand on black) |
| Background | Normal, Dim (Black/Dark sand styles: the lit background at half brightness, for less backlight) |
| Grains fall at | 15–85 % across the top, 5 % steps. The physics is tuned per position so the screen fills at midnight; nearer the edge a pile can't hold a full day |
| Stream sway | Off, Gentle, Wide: the stream drifts back and forth (widest after midnight, none by the next midnight) so sand lands on every letter |
| Colour | Sand, Mono, Amber, Red |
| Brightness | Low, Medium, High (dims the drawn pixels) |
| Clock | 12-hour / 24-hour |
| Falling sand | Low (8 fps), Gentle (15 fps), Smooth (30 fps), Off (sand lands once a minute). Fewer frames = less work for the TV |
| Pour in at start | On: when the screensaver starts, the clock appears first, then the day's sand so far rains down for a few seconds: it lands on the letters, fills them through their open tops, slides off and leaves pockets beneath, building the pile the day would really have made. Off: that pile appears at once |
| Vacuum before midnight | 1, 2, 5 (default) or 10 min before midnight a hole opens; sand feels gravity plus its pull, so distant piles erode from the surface like wind on a dune and nearby sand is pulled in. Letters lose their walls. Off: the floor opens at midnight instead. **Preview end of day** runs the 5-minute version now at 3× speed |
| Night schedule | On/Off, start and end in 30-minute steps |
| At night show | Black screen, Dim clock |
| Lower backlight at night | drops the backlight further during night hours |
| Midnight reset during night | On: the end-of-day vacuum (or the floor opening, if the vacuum is off) still plays, dimmed, if night mode covers it. Afterwards the screen goes back to your night setting |
| Evening warmth | A Malaysian city (or Singapore): colours warm and dim from sunset, worked out offline |
| Backlight while showing | Unchanged, 75 %, 50 %, 25 % of your backlight while the screensaver shows; restored afterwards |
| Keep as screensaver | Re-selects Sand Clock if a firmware update resets the screensaver |
| Updates | ▶ checks GitHub for a newer release, ▶ again installs it |

Dismissing the screensaver (any button) returns to whatever was on before; the app's own screens
close when the screensaver starts.

## Power tips (mini LED)

- Set the TV's **local dimming** to High. On a black background the dark zones then switch off.
- Lower the TV's own **backlight** setting. That matters more than anything drawn on screen.
- For real power off overnight, use the TV's scheduled power-off if it has one, or **Turn TV off after no use**. The app's night mode only blacks out the screen.
- If the screensaver seems late: Android keeps the screen on for 10 minutes when you press buttons just as it dims ("undim detector"). There is no menu for it; `adb shell device_config put attention_manager_service keep_screen_on_enabled false` turns it off (may reset after a reboot).

## Uninstall

```bash
adb uninstall com.local.sandclock
```
