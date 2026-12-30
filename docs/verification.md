# What was checked

Checked on 30 December 2026 for version 0.2.1. **We did not use a physical phone.** Device checks ran on an Android 11
emulator (720 × 1520, software-emulated CPU, emulated camera) in airplane mode.

## Results

| Suite | Result |
|---|---|
| `:core:test` | 70 of 70 passed. The scoring test was last run on 0.2.0; the code it measures has not changed |
| `:app:testDebugUnitTest` (Robolectric, Android 16) | 41 of 41 passed |
| `AppFlowTest` on the emulator, including adding and removing samples | 6 of 6 passed |
| Camera, outfit and backup tests on the emulator | 3 of 3 passed on 0.2.0. Not repeated on 0.2.1 |
| Photo networks on the emulator: outline trousers and remove the background | Passed, 1 of 1. Run just before the last change to how guide points are picked |
| One group photo from file to closet on the emulator | Passed on 0.2.0 in 28 minutes. Found both items: jeans as trousers, and a button-up shirt as a layer |
| `:app:lintDebug` | 0 errors, 4 warnings |

The device tests were started with `adb shell am instrument`. The Gradle task in the README runs the same tests; its task
graph was checked but the task itself was not run. This emulator does floating-point maths in software, so the first tap took
276 seconds there. That says nothing about a phone's speed.

## Automatic photo tools

The real networks were scored through the app's own code on photos they were not trained on. The photos come from Open Images
and show no people. They are not in this repository.

| Question | Result |
|---|---|
| Is a crop named exactly right, among 7 kinds? | 87% of 1,247 crops |
| Is upper wear called upper wear (shirt or layer)? | 93% of 347 |
| Is bottom wear called bottom wear? | 89% of 180 |
| Is upper wear mistaken for bottom wear, or the other way round? | Under 2% |
| When the app says "Looks like", is it right? | 91% of 1,128 |
| Group photo, items apart: how many items are found? | 85% of 241 items in 60 photos |
| Group photo, items apart: how many boxes are correct? | 88% |
| Group photo, items overlapping: found, and correct | 56% of 125 items, and 66% |
| Background removal against hand-drawn outlines, 200 photos | Typical match 94%; good (over 80%) on 74%; poor (under 50%) on 8% |
| Time to search one photo | About 0.7 seconds on a PC. Not measured on a phone |

Read these with care:

- The group photos were pasted together from real cut-out items on drawn backdrops. Real beds and floors are harder. By eye
  on 20 real photos, results were good on plain backgrounds and weak on busy ones.
- The cut-off for "not clothing" and the way outlines are chosen were tuned while looking at these sets, so the group and
  background results are slightly flattering.
- Some "missed" items are flaws in the set, such as one pair of jeans whose legs are not joined.
- Background removal works best on clothes. Shoes and shiny or see-through items lose parts or keep bits of background more often.
- Ethnic wear was never trained or scored. The app cannot recognise it.

Scripts and steps: [`tools/vision`](../tools/vision). Each script was run on a small sample after tidying. The full download
and training were run with the earlier versions of them.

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

## New in 0.2.0

| Behaviour | How it was checked |
|---|---|
| A group photo becomes separate, named items with no background | JVM test with stand-in networks; core test and the scores above with the real ones |
| A tap adds a missed item; a tap on the backdrop does not | Tests. The second was a bug found by the test and fixed |
| An item the app can't name must be named before saving | Screen test |
| Phone that can't run the networks | Test: says so, and boxes can be drawn by hand |
| Crash during the search | Test: reopening does not start it again |
| Words such as `not black`, typing slips, Telugu and Hindi | Tests. Not reviewed by a native reader |
| Damaged database is rebuilt from the safety copy | Test that overwrites the database file |
| One missing photo no longer blocks a backup | Test |

## Not tested

- The photo tools on a real phone: speed, memory and results on your clothes.
- Physical phones in general: camera quality, colour estimates under real light, speed, battery.
- Android's file picker and photo picker. The emulator image has neither, so backup and restore used a plain file there.
- Real wardrobe photos through the whole app. Real photos were used only to score the networks.
- TalkBack by a person. Labels and actions exist, and font size 1.3 on a 360 dp screen was rendered.
- Upgrading the database to a second version, as there is only version 1.

## Found while testing

- **Fixed:** "Choose photo" closed the app on a phone without a file picker. It now shows a message. Regression test added.
- **Fixed:** the lock and colour label of an accessory were cut off by the mirror's curved edge.
- **Fixed in 0.1.1, reported by the owner on their phone:** the mirror still showed 0 after "Try the demo wardrobe". The next
  page did not say that nothing was added yet. It now has one "Add demo wardrobe" button and then opens the mirror.
- **Fixed in 0.2.0:** boxes drawn by hand around shoes kept a patch of background, found by looking at the cutouts.
- **Fixed in 0.2.0:** a damaged database lost every item, one missing photo blocked the whole backup, and Telugu or Hindi
  words were split at their vowel signs in search.
- **Fixed in 0.2.1, reported by the owner:** the mirror showed 0 with nothing to try. Samples now take one tap, the mirror says
  which kind of item is missing, and a drawn sample photo shows the automatic tools. The drawing was adjusted until the
  networks named every item, so it is a demonstration and not evidence of accuracy.
- **Fixed in 0.2.1:** a message after adding samples covered the Ideas button. Found by a test.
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

Building does download Gradle, the Android SDK and libraries from their public servers. Making the networks also downloaded
public photos and labels from Open Images, and two Google networks. All were free, and nothing was uploaded.

If a backend is added, these would drive cost:

- **Suggestions:** requests per owner, and items per request. The 15-item demo body is 1,172 bytes without spaces, about 80 bytes an item.
- **Outfit pictures:** likely the largest cost, since image services usually charge per picture and people retry. Demo crops average 35 KB each.
- **Fixed costs:** hosting, sign-in and rate limiting.

Local ideas cost nothing, so a backend can stay optional.

## Deferred

- A real backend, network client and online picture service. Both services are local stand-ins.
- Encrypted backups, and undo that survives closing the app.
- Telugu or Hindi screens (only search words work so far), and your own categories.
- Recognising ethnic wear, and separating overlapping clothes reliably.
- Choosing several photos at once.
- Release signing and store publishing.

## Limits of the models

- Ranking is a fixed set of rules, not a trained model. It does not learn your taste.
- Colour names are the nearest of 27 fixed colours. Patterns get one colour.
- The photo tools miss or misname some items, as the scores above show. The owner checks each one before saving.
- If the outline network finds nothing clear, a simple colour match from the photo's edges is used instead.
- Word search knows a fixed list of words. It does not understand full sentences, and it shows the words it did not use.
- The outline network's makers rule out cutting out people without their consent. Photograph clothes, not other people.
- Nothing in the app judges size, drape or fit.
