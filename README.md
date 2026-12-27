# BINARY AI OVERLAY

Android floating analysis assistant for Pocket Option demo testing.

## Current milestone
- Android overlay permission flow and movable floating panel.
- User-approved screen capture permission flow (MediaProjection).
- Local analysis shell; no broker login, credentials, trade execution, or claims of guaranteed prediction.
- Demo-only validation and auditable prediction history are planned.

## Build
Open this project in Android Studio, or run `./gradlew assembleDebug` after adding the Gradle wrapper.

GitHub Actions builds a debug APK on pushes to `main`.

## Important limitations
The app analyzes only screen content the user explicitly shares. Pocket Option may change its interface, and chart recognition needs calibration. News and independent market data are separate inputs; OTC prices may not track public market feeds. All forecasts are experimental and must be evaluated on a sufficiently large demo sample before any real-money consideration.
