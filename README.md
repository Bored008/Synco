# Synco

Multi-device synchronized audio streaming (1 host → N listener phones) built with **Kotlin Multiplatform (KMP)**, **Compose Multiplatform**, and a native **C++ / Oboe (AAudio)** low-latency engine.

- **`shared/`** — KMP wire protocol (`WireProtocol.kt`), 2D Kalman clock sync (`KalmanClockSync.kt`), and shared Compose M3 UI (`SyncoScreen.kt`)
- **`androidApp/`** — Android foreground services, JNI bridge, lock-free SPSC ring buffer, `±0.5%` drift resampler, and Oboe player
- **`iosApp/`** — SwiftUI wrapper hosting `SyncoShared` (build `.ipa` on macOS + Xcode)

See [docs/architecture.md](docs/architecture.md) for the full architecture and protocol spec.
