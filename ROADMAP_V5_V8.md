# BINARY AI OVERLAY — release plan

## Release policy

- 1.0.0 is the user's current baseline. Keep `main` unchanged until a release candidate passes the gates below.
- Do not publish intermediate feature APKs. The next user-facing test build is 5.0.0.
- 8.0.0 is a later validation milestone, not a promise that a higher version number makes the model accurate.
- A successful Gradle build is necessary but never sufficient for release.
- Never describe a heuristic score or model confidence as a calibrated probability of winning.

## Current repository audit (2026-12-27)

- Android module currently declares only ML Kit Text Recognition and Google Play Services Tasks as runtime dependencies.
- No chart-specific trained vision model is packaged in the Android app at this point.
- `SetupScanner` is a Kotlin heuristic pre-filter over candle coordinates, not a trained neural network.
- The current CI workflow only runs `gradle assembleDebug` and uploads the APK. It does not run unit tests, instrumentation tests, model validation, screenshot fixtures, or APK smoke tests.
- The Gradle metadata currently says `versionCode 3` and `versionName 0.2.0-beta`; this does not match the user's stated 1.0.0 baseline. Resolve release numbering explicitly before the 5.0.0 candidate.
- APK size alone is not evidence that a feature was integrated. A real bundled model/runtime should be visible in dependencies/assets and model metadata; cloud-only features may add little APK size.

## Target architecture for 5.0.0

1. **Frame acquisition and chart parsing**
   - Crop chart region; reject browser chrome, broker controls and overlay itself.
   - Detect chart bounds, candle bodies/wicks, price scale, timeframe and instrument.
   - Track chart movement and avoid treating the same frame as a new observation.
   - OCR only where required; confidence and pair mismatch must block directional output.

2. **Local vision inference**
   - Evaluate candidate detectors/classifiers with reproducible licenses and model cards.
   - Prefer a supported Android runtime (LiteRT/TensorFlow Lite or ONNX Runtime Mobile) and a quantized model only after measuring accuracy/latency on representative mobile screenshots.
   - Detect candle/price-action structures, trendlines, support/resistance, breakouts, retests, volatility and chart regime.
   - No detector is allowed to create a trade signal from a shape label alone.

3. **Signal engine**
   - Separate candidate detection from confirmation.
   - Require multi-factor confluence, fresh data, readable chart, known pair/timeframe, expiry compatibility and a minimum quality threshold.
   - Output BUY / SELL / WAIT, candidate zone, invalidation level, expiry, reasons, data freshness and confidence calibration status.
   - Default to WAIT when uncertain. Never place trades or press broker buttons.

4. **Cloud verification**
   - DeepSeek is an optional second opinion/explanation, not a blocking dependency for the local scan.
   - Use request timeout, cancellation, image-size limits, cache/deduplication and explicit stale-response handling.
   - Never overwrite a newer local result with an older network response.

5. **Overlay UX**
   - Compact movable/collapsible panel.
   - Main state always visible: pair, timeframe, scan status, last result, age of result.
   - Candidate list with direction, entry zone, expiry, quality and reason.
   - Clear states for no chart, insufficient candles, pair mismatch, network wait and no valid setup.
   - No blank controls, clipped labels or overlapping broker controls.

6. **Learning and validation**
   - Store anonymized feature/outcome records locally with user consent and exportable diagnostics.
   - Distinguish price-movement proxy labels from actual broker trade outcomes.
   - Keep train/validation/test data separated by time; prevent leakage from adjacent candles/screenshots.
   - Evaluate precision, recall, false-positive rate, calibration, latency and coverage by pair/timeframe/regime.
   - Do not promote an online learner until it beats a fixed baseline on held-out data.

## Mandatory release gates for 5.0.0

- Clean Gradle build and dependency/license audit.
- Unit tests for candle extraction, OCR normalization, pair matching, timeframe parsing, pattern detectors, signal gating and expiry logic.
- Instrumentation/smoke tests for permissions, screen capture lifecycle, overlay show/hide, selectors, orientation/resolution changes and recovery after app backgrounding.
- Golden screenshot fixture suite covering different broker layouts, dark/light themes, OTC/non-OTC labels, zoom levels, overlays, partial charts and misleading UI text.
- Model benchmark report on a held-out labeled set: per-class precision/recall, false positives, latency on a representative Android device, and failure cases.
- Replay test: identical input must produce deterministic analysis; stale cloud replies must not replace fresh results.
- APK inspection: version metadata, packaged model assets, permissions, size breakdown, ABI coverage and SHA-256.
- No release if a required test fails or if model performance is unmeasured.

## 8.0.0 direction

- Multi-model ensemble only if it improves held-out metrics over 5.0.0.
- More instruments/timeframes/layouts, model update mechanism with integrity checks, diagnostics export and robust offline mode.
- Re-run the full release gate suite; no automatic promotion based on feature count or APK size.
