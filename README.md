# Wardrobe Mirror

Photograph your clothes, mix them on a body outline before you dress, and save the outfits you like.
Everything stays on the phone, including the networks that find clothes in your photos.
The app has no internet permission, no account and no paid service.

| Mirror | Layers, dark, locked shirt | Items found in one photo | Ideas from your words |
|---|---|---|---|
| ![Mirror](docs/screenshots/mirror.png) | ![Layers](docs/screenshots/mirror-dark-layered.png) | ![Crop](docs/screenshots/crop-found-items.png) | ![Ideas](docs/screenshots/ideas-described.png) |

The clothes in these pictures are drawn by code. No real photos are in this repository.

**The outline shows pictures only. It does not predict size or fit.**

## Set up

You need JDK 17 or newer and the Android SDK (platform 36). Android Studio includes both.
Without Android Studio, put your SDK path in `local.properties`:

```bash
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
```

Build the app:

```bash
./gradlew :app:assembleDebug
```

Install it on a phone with USB debugging on (Android 8 or newer):

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Then open **Wardrobe Mirror** and tap **Add sample clothes**. The mirror should say **75 combinations**.
Send one shirt to the laundry in **Closet** and it says **60**. To see the automatic photo tools, open **More** and tap
**Try a sample photo**. **Remove sample clothes** is on the same page.

## Test

| What | Command | Needs |
|---|---|---|
| Rules, backup format, undo | `./gradlew :core:test` | JDK only |
| Database, photos and screens | `./gradlew :app:testDebugUnitTest` | Android SDK |
| Camera, dialogs, backup on a device | `./gradlew :app:connectedDeviceTestAndroidTest -PonDevice` | A phone or emulator in airplane mode |
| Redraw the demo and examples | `./gradlew :demo:run` | JDK only |

Device tests empty the wardrobe they use, so they install as a separate app (`com.offlinewardrobe.app.devicetest`).
Your own wardrobe is not touched. `:app:testDebugUnitTest` also refreshes the pictures in `docs/screenshots`.

Results so far, and what is still untested: [`docs/verification.md`](docs/verification.md).

## What it does

- **Add items** with the camera or Android's photo picker. The app finds each piece of clothing in the photo, removes its
  background and suggests upper wear, layer, bottom wear, dress, footwear or accessory. You check it before it is saved.
  Tap a missed item to add it, or draw a box by hand. The original photo is stored once.
- **Edit** the crop, category, colour, tags and where the item sits on the outline.
- **Mix** by swiping. Lock a piece to keep it while the rest change. Motion follows the phone's setting or your own.
- **Laundry**: dirty pieces are left out unless you turn them on in **More**.
- **Search and ideas in your own words**, such as `office, blue shirt, not black`. Common Telugu and Hindi clothing words
  and small typing slips work too. Words it can't use are shown.
- **Ideas** are ranked on the phone by colour, contrast, shared tags, occasion and how recently you wore a piece.
- **Plan** five days, search offline, mark favourites, and undo up to 20 changes until the app closes.
- **Back up** to one ZIP with `backup.json` and every photo. Restore shows a preview first and never deletes items.

Shirts, trousers, dresses, footwear, ethnic wear, layers and accessories are supported. Ethnic wear fills the whole outline
by default, so it is counted as a full outfit beside the shirt × trousers × footwear number. Set a piece to
**Top only (kurta)** or **Bottom only** to mix it with the rest.

## Good to know

- Colours are estimates from the photo. They read "Approx." until you confirm them.
- **For the best automatic results**, lay clothes on a plain surface with a gap between them. Overlapping clothes and busy
  backgrounds are often missed. Kurtas and sarees must be set to **Ethnic wear** by hand. The original photo never changes.
- The photo tools run on the phone and nothing is uploaded. They work on phones with ARM processors, which is nearly all of them.
  Elsewhere the app still works and you draw the boxes.
- After each change the app also keeps a second copy of its list, in case Android finds the database damaged. That copy is on
  the same phone, so it does not replace a backup.
- **The backup is not encrypted.** It includes your original photos, which can hold the time and place they were taken.
- Android's own cloud backup is off for this app. If you lose the phone without a backup file, the wardrobe is gone.
- If you refuse camera access, your items stay and you can still choose photos. The picker needs no permission.

## How it is built

| Module | Holds |
|---|---|
| `core` | Plain Kotlin: combinations, ranking, colours, planner, backup format, undo edits, finding clothes, word search, `/suggest` contract |
| `app` | Compose screens, CameraX, Room, private image files |
| `demo` | Draws the sample clothes and the sample photo |
| `tools/vision` | How the two photo networks were made and scored. Not needed to build the app |

Room tables: `garment`, `category`, `outfit`, `outfit_item`, `wear_event`, `clean_state`
([exported schema](app/schemas/com.offlinewardrobe.app.data.WardrobeDatabase/1.json)).
Formats: [`backup.json`](docs/schema/backup.schema.json) and [`POST /suggest`](docs/suggest-api.md), with samples in
[`docs/examples`](docs/examples).

Design choices and failure handling: [`docs/design/offline-wardrobe.md`](docs/design/offline-wardrobe.md).

Photos are named by their SHA-256 in app-private storage. A photo no longer used by any item, or by undo, is set aside
after 24 hours and deleted 7 days later.

## Roll back

| To undo | Do this |
|---|---|
| A change in the app | Tap **Undo**, before you close the app |
| Lost or damaged items | **More → Backup and restore → Choose a backup file**, then check the preview |
| A code change | `git revert <commit>` and build again |
| The installed version | **Save a backup file first.** Uninstall, install the older APK, then restore |
| Everything | Uninstall the app. This deletes all items and photos on the phone |

Android keeps your data when you install a newer APK signed with the same key. It does not allow an older one over a
newer one, which is why going back needs a backup. Debug builds are signed with your computer's own debug key, so an APK
built on another computer also needs an uninstall first.
