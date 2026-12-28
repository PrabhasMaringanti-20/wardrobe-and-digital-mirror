# `POST /suggest` (planned, not built)

The app has no backend and no internet permission. This file describes the contract the app already codes against, so a
backend can be added later without changing the screens. Today `LocalFakeStylingService` answers on the phone.

Schema: [`schema/suggest.schema.json`](schema/suggest.schema.json). Example body: [`examples/suggest-request.json`](examples/suggest-request.json).

## Request

```json
{
  "schemaVersion": 1,
  "occasion": "work",
  "maxResults": 5,
  "items": [
    { "ref": "top-1", "slot": "TOP", "colour": "white", "tags": ["work"] },
    { "ref": "bottom-1", "slot": "BOTTOM", "colour": "navy", "tags": ["work"] },
    { "ref": "footwear-1", "slot": "FOOTWEAR", "colour": "brown", "tags": ["work"] }
  ]
}
```

- Only clean items are listed.
- `ref` is made up for one request. The map from `ref` to a real item never leaves the phone.
- `colour`, `tags` and `occasion` are left out when the owner switches them off on the consent screen.
- `tags` holds only the four built-in occasion words. The owner's own tags, item names, photos, ids and dates are never sent.

## Response

```json
{
  "schemaVersion": 1,
  "suggestions": [{ "refs": ["top-1", "bottom-1", "footwear-1"], "note": "Light and dark contrast" }]
}
```

The app treats the answer as untrusted. It drops unknown refs and incomplete outfits, and shows `note` as plain text cut
to 60 characters. Nothing in an answer can change the wardrobe.

Any other status, a timeout or no network leads to "No network connection" or a similar message. Local ideas keep working.

## Consent

`StylingService.suggest` accepts only an `ApprovedTransfer`. That object can be made only from the exact text shown on the
consent screen. `PhotoPreviewService` works the same way with `ApprovedPhotos`.

## Adding a real backend

1. Keep the AI provider's key on the backend. The phone should hold no provider key.
2. Give the backend its own per-install sign-in and rate limit, or anyone could spend your credit.
3. Write a `StylingService` with `remote = true` that posts `ApprovedTransfer.payload` and calls `ledger.record(true)`.
4. Swap it in at `AppContainer.styling` in `WardrobeApp.kt`.
5. In `AndroidManifest.xml`, delete the two lines that remove `INTERNET` and `ACCESS_NETWORK_STATE`, then request `INTERNET`.
6. Update the consent screen's "This is a simulation" notice, and the test that asserts there is no network permission.
