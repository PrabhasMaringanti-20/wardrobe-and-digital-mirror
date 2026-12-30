# Design review: Wardrobe Mirror

Reviewed on 30 December 2026 for version 0.2.0, with the system-design checklists for scope, estimates, storage, photo files,
failure handling and API design. Results and limits: [`../verification.md`](../verification.md).

## Scope

**In:** one owner, one phone, no account, no network. Photograph clothes, mix them, save outfits, plan, back up.
**Out:** sharing, sync between phones, shopping, size or fit.
**Must hold:** nothing the owner saved is lost by a crash, a refused permission or a failed import. Nothing leaves the phone.

## Size

These are estimates for a large wardrobe, not measurements, except where marked.

| Quantity | Estimate | What it decides |
|---|---|---|
| Items | 300, with 1,500 rows in all | One SQLite file is far more than enough. Reading it whole is fine |
| Changes | Under 100 a day | One lock and whole-wardrobe undo steps are simple and fast enough |
| Photos | 300 × (3 MB original + 0.1 MB crop) ≈ 1 GB | Photos are files, not database rows. Originals dominate, so each is stored once |
| Combinations | 100 × 100 × 30 = 300,000 | Counted by multiplying, and listed only as needed |
| Network size | 6.2 MB and 1.9 MB (measured) | Small enough to ship inside the app |
| Working memory | About 60 MB while adding a photo | Freed when the editor closes |

## Shape

```
Camera / photo picker
        │ one staged file
        ▼
ClothesFinder ── ItemFinder (plain Kotlin) ── VisionModels ── ONNX Runtime, on the phone
        │ suggested boxes and categories, corrected by the owner
        ▼
WardrobeRepository (one lock)
   ├── Room: rows ──────────────► SafetyCopy: the same rows as JSON
   ├── ImageStore: files named by SHA-256
   └── BackupArchive: ZIP the owner keeps elsewhere
```

## Main choices

| Choice | Gives | Costs | Change it when |
|---|---|---|---|
| Networks run on the phone | Private, free, works offline | A 36 MB larger APK (52 MB in all); less accurate than big online models | Owners accept uploads and want better results |
| Tap-to-outline network plus our own search for where to tap | Handles any garment, and can be corrected with a tap | Several runs per photo; overlapping clothes stay hard | A small open clothing outliner with a clear licence appears |
| ONNX Runtime | The same files run in PC tests and on the phone | Large native library | The app has to be much smaller |
| Word list for text, not a language model | Predictable, instant, readable, covers Telugu and Hindi words | Knows only its words. It shows the ones it did not use | Owners often type words it does not know |
| Whole-wardrobe undo steps | Undo cannot half-work | Undo is lost when the app closes | Undo after a restart matters |
| Files named by content | No duplicates; damage can be noticed | Needs a clean-up step for unused files | Never, at this size |
| Backup is a file the owner saves | No server, no account | No backup if the owner forgets | Automatic backup is worth a cloud account |

## What happens when something breaks

| Failure | Before this review | Now |
|---|---|---|
| Database file damaged | **Items lost.** Android replaces it with an empty one | Rows return from the safety copy, and the owner is told |
| Database and safety copy both damaged | **Photos were cleaned up later** | Photos are left alone |
| One photo file missing | **The whole backup failed** | The rest is backed up and the missing items are named |
| Power lost while saving a photo | A cut-short file could stay and be reused | The file is flushed first, and a wrong-sized one is replaced |
| Networks cannot run on this phone | New risk | The app says so and the owner draws boxes |
| Networks crash the app on one photo | New risk | The photo reopens for marking by hand, with no repeat |
| Networks guess wrong | New risk | Nothing is saved until the owner checks it. Unsure guesses say so |
| App closed while marking items | Boxes come back | The same |
| Phone lost | Needs a backup file | The same. This is the largest remaining risk |

## `POST /suggest`

Still a plan with no network code. This review added what was missing from the contract: one error shape, size limits, a
timeout, and a rule that stops a repeated tap from costing twice. See [`../suggest-api.md`](../suggest-api.md).

## Not needed here

Load balancing, sharding, replication, message queues, caches across machines, content delivery, service discovery and
consensus solve problems of many users or many machines. This app has one of each. Adding them would only add ways to fail.

## Score

Judged by the author of the code, so treat it as a self-check. 0 is absent, 5 is strong.

| Area | Score | Why not higher |
|---|---|---|
| Scope and assumptions | 5 | |
| Estimates | 4 | Speed and storage are not measured on a real phone |
| Data and files | 4 | No second database version yet, so upgrades are untested |
| Trade-offs stated | 4 | |
| Failure handling | 4 | Protection from a lost phone depends on the owner |
| Interfaces | 4 | `/suggest` has never met a real server |
| Knowing how it behaves in use | **2, weakest** | No physical-phone run by us, and no error record the owner could share |

To raise the weakest score: test on the owner's phone with real clothes, then add an on-phone error log the owner can choose
to share.
