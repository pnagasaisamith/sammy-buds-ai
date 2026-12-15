# Gemini integration

## Status
- **Connected and working** (verified earlier on the device): Gemini answered questions and applied the Chill vibe through a typed action.
- **Model:** auto-discovered via `GET v1beta/models`, which picks the newest general Flash model. The app currently shows **`gemini-3.8-flash`**. The hard-coded `gemini-2.5-flash` returned HTTP 404 ("no longer available") for this key, which is why discovery exists. The user can also pick a model from the list a key test returns.
- **Endpoint:** `v1beta/models/{model}:generateContent`, with `responseMimeType: application/json`.

## Keys
- Entered by the user in the app (AI → Gemini provider). Never in source, the APK or logs.
- Stored with **AES-256-GCM under a non-exportable Android Keystore key** (`SecureStore`).
  - Older plain-prefs keys are migrated and then deleted.
  - Verified on the device: 0 plain key entries remain, and the encrypted slots `gemini1` and `gemini2` hold no plaintext.
- **Backup policy:**
  - The backup key is used only when the primary fails with network, 5xx, 400, 401 or 403.
  - **HTTP 429 (quota) is reported, not routed around.**
- **Per-key test button:** lists the models available to that key, sends one tiny request, and shows the latency and chosen model.
  - Free-tier eligibility differs per model and per project. The UI says a listed model is not necessarily free.
- **Usage counters:** ok and error counts per key per day, plus the last error code. Counts only, no content.
- **Cloud AI toggle:** off means only the on-device intent parser runs.

## Safety of actions
- The model returns JSON. `parseReply` keeps at most 6 actions and only these types:
  - `noise`, `vibe`, `eq`, `switch`, `smart_anc`, `custom_eq` (exactly 6 integers in −6..6) and `battery`.
- Each action maps to a typed `BudAction` that runs through the same verified engine calls as the UI. The model **cannot** create Bluetooth packets.

## Context sent
- The user's message, the last 8 chat turns, a one-line bud state summary (noise, EQ, switches, battery), and user memory if enabled.
- No microphone audio, notifications or location are sent.

## Not tested yet
- The per-key test button. The phone locked during the test.
- A forced backup fallback.
- The `custom_eq` and `smart_anc` actions from Gemini.
