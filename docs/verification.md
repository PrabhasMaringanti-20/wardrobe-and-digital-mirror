# What was checked

Checked on 28 December 2026. **No physical phone was used.** Device checks ran on an Android 11 emulator (720 × 1520,
software-emulated CPU, emulated camera) in airplane mode.

## Results

| Suite | Result |
|---|---|
| `:core:test` | 52 of 52 passed |
| `:app:testDebugUnitTest` (Robolectric, Android 16) | 31 of 31 passed |
| Device tests on the emulator | 8 of 8 passed on version 0.1.0. Not rerun for 0.1.1 |
| `:app:lintDebug` | 0 errors, 4 warnings |

The device tests were started with `adb shell am instrument`, one class at a time. The Gradle task in the README runs the
same tests; its task graph was checked but the task itself was not run. The camera test was corrected once and rerun alone:
its first version never pressed the shutter.

## Acceptance

| Requirement | Verified | How |
|---|---|---|
| 5 shirts, 5 trousers, 3 shoes give 75 distinct combinations | Yes | Core, database and emulator tests. [Example output](examples/combinations.txt) |
| One dirty shirt gives 60 | Yes | Same tests, through the Closet button on the emulator |
| Capture and save in airplane mode | Yes, emulated camera | By hand and by device test |
| Restart keeps everything | Yes | Forced stop and restart by hand; also after installing a newer build over the old one |
| Restore from backup, then edit an outfit | Yes, with a plain file | Device test: back up, empty the wardrobe, preview, restore, edit |
| Refusing the camera keeps items | Yes | Refused on the emulator with 19 items saved; all stayed |
| No network keeps items | Yes | Every device check ran in airplane mode. The simulated stylist's "No network" answer is also tested |
| Refusing photo access keeps items | Yes, on the JVM | The app asks for no photo permission. A photo that Android refuses to open changes nothing |

## Not tested

- Any physical phone: camera quality, colour estimates under real light, speed, battery.
- Android's file picker and photo picker. The emulator image has neither, so backup and restore used a plain file there.
- Real clothes photos. All inputs were drawn by code or came from the emulator's test scene.
- TalkBack by a person. Labels and actions exist, and font size 1.3 on a 360 dp screen was rendered.
- Upgrading the database to a second version, as there is only version 1.

## Found while testing

- **Fixed:** "Choose photo" closed the app on a phone without a file picker. It now shows a message. Regression test added.
- **Fixed:** the lock and colour label of an accessory were cut off by the mirror's curved edge.
- **Fixed in 0.1.1, reported by the owner on their phone:** the mirror still showed 0 after "Try the demo wardrobe". The next
  page did not say that nothing was added yet. It now has one "Add demo wardrobe" button and then opens the mirror.
- **Slow on the emulator:** the app took about 21 seconds to open, and Android once reported it as not responding while a
  dialog opened. The trace showed the main thread idle. Speed on a real phone is unmeasured.
- **Test tool limit:** Robolectric never settles when any Compose text field is inside a dialog. Real Android 11 does, so the
  save dialog is covered by a device test only.

## Phone screen review

| Size | Theme and text | Method |
|---|---|---|
| 411 × 891 dp | Light, and dark for the mirror | Rendered on the JVM |
| 360 × 640 dp | Light, text at 1.3 | Rendered on the JVM (mirror only) |
| 411 × 869 dp | Light | Running app on the emulator |

## External calls and cost

| Measured | Count |
|---|---|
| Online calls by the app (`CallLedger`) | 0 |
| Network usage rows Android recorded for the app | 0 |
| Internet permission in the built APK | None. `CAMERA` is the only permission it asks you for |
| Paid calls while building or testing | 0 |

Building does download Gradle, the Android SDK and libraries from their public servers.

If a backend is added, these would drive cost:

- **Suggestions:** requests per owner, and items per request. The 15-item demo body is 1,172 bytes without spaces, about 80 bytes an item.
- **Outfit pictures:** likely the largest cost, since image services usually charge per picture and people retry. Demo crops average 35 KB each.
- **Fixed costs:** hosting, sign-in and rate limiting.

Local ideas cost nothing, so a backend can stay optional.

## Deferred

- A real backend, network client and online picture service. Both services are local stand-ins.
- Encrypted backups, and undo that survives closing the app.
- Languages other than English, and your own categories.
- Choosing several photos at once.
- Release signing and store publishing.

## Limits of the models

- Ranking is a fixed set of rules, not a trained model. It does not learn your taste.
- Colour names are the nearest of 27 fixed colours. Patterns get one colour.
- Background hiding is a simple colour match from the photo's edges. It fails on busy or similar-coloured backdrops.
- Nothing in the app judges size, drape or fit.
