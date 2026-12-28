# Wardrobe Mirror

Photograph your clothes, mix them on a body outline before you dress, and save the outfits you like.
Everything stays on the phone. The app has no internet permission, no account and no paid service.

| Mirror | Layers, dark, locked shirt | Two items from one photo | Before anything is sent |
|---|---|---|---|
| ![Mirror](docs/screenshots/mirror.png) | ![Layers](docs/screenshots/mirror-dark-layered.png) | ![Crop](docs/screenshots/crop-two-items.png) | ![Consent](docs/screenshots/consent.png) |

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

Then open **Wardrobe Mirror** and tap **Try the demo wardrobe**. You see what it will add before anything changes.
The mirror should say **75 combinations**. Send one shirt to the laundry in **Closet** and it says **60**.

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

- **Add items** with the camera or Android's photo picker. Mark several items in one photo; the original is stored once.
- **Edit** the crop, category, colour, tags and where the item sits on the outline.
- **Mix** by swiping. Lock a piece to keep it while the rest change. Motion follows the phone's setting or your own.
- **Laundry**: dirty pieces are left out unless you turn them on in **More**.
- **Ideas** are ranked on the phone by colour, contrast, shared tags, occasion and how recently you wore a piece.
- **Plan** five days, search offline, mark favourites, and undo up to 20 changes until the app closes.
- **Back up** to one ZIP with `backup.json` and every photo. Restore shows a preview first and never deletes items.

Shirts, trousers, footwear, ethnic wear, layers and accessories are supported. Ethnic wear fills the whole outline
by default, so it is counted as a full outfit beside the shirt × trousers × footwear number. Set a piece to
**Top only (kurta)** or **Bottom only** to mix it with the rest.

## Good to know

- Colours are estimates from the photo. They read "Approx." until you confirm them.
- **Hide plain background** works best on a plain backdrop that contrasts with the item. A white shirt on a pale wall can
  lose parts, so it is off until you turn it on, and the original photo is never changed.
- **The backup is not encrypted.** It includes your original photos, which can hold the time and place they were taken.
- Android's own cloud backup is off for this app. If you lose the phone without a backup file, the wardrobe is gone.
- If you refuse camera access, your items stay and you can still choose photos. The picker needs no permission.

## How it is built

| Module | Holds |
|---|---|
| `core` | Plain Kotlin: combinations, ranking, colours, planner, backup format, undo edits, `/suggest` contract |
| `app` | Compose screens, CameraX, Room, private image files |
| `demo` | Draws the sample clothes and packs them as a backup |

Room tables: `garment`, `category`, `outfit`, `outfit_item`, `wear_event`, `clean_state`
([exported schema](app/schemas/com.offlinewardrobe.app.data.WardrobeDatabase/1.json)).
Formats: [`backup.json`](docs/schema/backup.schema.json) and [`POST /suggest`](docs/suggest-api.md), with samples in
[`docs/examples`](docs/examples).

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
