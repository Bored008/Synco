# Synco Design System (`DESIGN.md`)

> **Style Direction:** Warm Playful Neo-Brutalist / Tactile Flat-Sticker UI  
> **Source Aesthetic:** Derived from the approved Synco visual reference (`warm off-white paper canvas`, `thin crisp charcoal ink borders`, `tilted flat-sticker badges`, `bold geometric uppercase display type`, `coral/cobalt/lavender/mint/yellow accents`, `minimalist equalizer waveforms`, and `pill-shaped bottom icon nav`).  
> **Product:** **Synco** — 1-to-N low-latency stereo audio sync over local Wi-Fi or an ephemeral private hotspot (Kotlin Multiplatform / Compose Multiplatform + Google Oboe + libopus `v1.5.2`).

---

## 1. Visual Foundations & Principles

1. **Tactile Paper, Not Sterile SaaS** — Screens sit on a warm off-white paper canvas (`#F6F3EA`) with crisp `1.5px` charcoal ink outlines (`#1B1F27`) instead of blurry drop shadows or glassmorphism.
2. **Playful, Scannable Sticker Hierarchy** — Status labels (`BETA`, `LOCAL`, `LIVE`, `SYNCED`, `LOCKING`, `PRIVATE`, `NEW`) use flat, ink-bordered sticker badges subtly tilted (`-8°` to `+8°`) that overlap card edges to create personality without clutter.
3. **Zero Ambiguity Between Host & Join** — **Host a Room** and **Join a Room** are visually separate, independently color-coded sections (`Coral + Cobalt` vs `Mint + Lavender`). A first-time user can tell within 1 second where to start broadcasting vs where to connect.
4. **Logo-First Header (Never a Search Box)** — The top app bar displays the transparent Synco 8-fold radial emblem SVG + bold uppercase `SYNCO` wordmark + tilted `BETA`/`LOCAL` sticker. **Do not place a rectangular text input or search bar in the top app bar.**
5. **Privacy-First Connection UX** — Joining happens via QR scan and ephemeral hotspot credentials; users never have to type or share their personal hotspot password.

---

## 2. Color Palette & Semantic Tokens

### 2.1 Core Neutrals & Surfaces

| Token | Hex | Role |
| :--- | :--- | :--- |
| `canvas.paper` | `#F6F3EA` | App background canvas (warm cream paper) |
| `surface.card` | `#FCFBF7` | Primary card, modal, and pill-nav background |
| `surface.pure` | `#FFFFFF` | QR pass backing, inner tiles, secondary buttons |
| `surface.subtle` | `#EFECE2` | Muted track backgrounds, chip fills, divider tints |
| `ink.primary` | `#1B1F27` | Primary text, card borders, icons, solid transport buttons |
| `ink.secondary` | `#525866` | Captions, host metadata, helper copy |
| `ink.muted` | `#8D93A0` | Disabled states, inactive waveform bars |
| `border.ink` | `#1B1F27` | Crisp neo-brutalist border stroke (`1.5px` standard) |
| `border.hairline` | `#D7D3C7` | Subtle internal row separators when ink stroke is too heavy |

### 2.2 Accent & Sticker Palette

| Token | Hex | On-Color | Synco Semantic Role |
| :--- | :--- | :--- | :--- |
| `accent.coral` | `#FF715B` | `#FFFFFF` / `#1B1F27` | **Host a Room** header band, live broadcast badge, stop/end accents, `TRENDING`/`LIVE` stickers |
| `accent.coralSoft` | `#FFE0DA` | `#1B1F27` | Decorative background shape, Host subtle tint |
| `accent.cobalt` | `#2D55D6` | `#FFFFFF` | Primary active CTA (Follow/Connect/Host), audio waveform played fill, active slider track, QR accent ring |
| `accent.cobaltSoft` | `#DCE4FB` | `#1B1F27` | Selected room highlight, cobalt icon container |
| `accent.lavender` | `#BDB4F8` | `#1B1F27` | **Join a Room** secondary accent, list play/join circle icons, `NEW`/`SYNCING` stickers |
| `accent.mint` | `#A6EAD9` | `#1B1F27` | **Join a Room** primary accent, `SYNCED`/`PLAYING`/`LOCAL` stickers, Kalman locked status |
| `accent.yellow` | `#FAF03E` | `#1B1F27` | High-attention notices (`NOW PLAYING`, `PRIVATE HOTSPOT`, latency warning, alert banner) |
| `accent.pink` | `#FF6B9E` | `#1B1F27` | Optional favorite/pinned room heart badge |

### 2.3 Decorative Canvas Shapes (Optional, Low-Contrast)
- Place at most **2–3 large, flat organic shapes** peeking behind the content margin using `accent.coralSoft` (`#FFE0DA`), `accent.mint` at `35%` opacity, or `accent.coral` at `70%` opacity off-edge. Never place decorative blobs behind readable body text.

---

## 3. Typography

### 3.1 Google Font Pairing
- **Display / Wordmark / Headings / Stickers / Numerals:** `Space Grotesk` (`500`, `600`, `700`) — crisp geometric grotesque with strong uppercase punch and tabular-friendly figures.
- **Body / UI Labels / Descriptions:** `DM Sans` (`400`, `500`, `600`, `700`) — clean, warm, legible humanist-geometric sans at small mobile sizes.
- **Technical Tokens (`synco://`, IP, port, ms offset):** `JetBrains Mono` (`500`, `600`).

```css
/* Google Fonts Import */
@import url('https://fonts.googleapis.com/css2?family=DM+Sans:wght@400;500;600;700&family=JetBrains+Mono:wght@500;600&family=Space+Grotesk:wght@500;600;700&display=swap');
```

### 3.2 Type Scale

| Style Token | Font | Size / Line-Height | Weight | Tracking | Usage |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `display.wordmark` | Space Grotesk | `28px / 30px` | 700 | `-0.02em` | Top header `SYNCO` wordmark (uppercase) |
| `heading.card` | Space Grotesk | `20px / 24px` | 700 | `-0.01em` | Section headers (`HOST A ROOM`, `JOIN A ROOM`) |
| `heading.title` | Space Grotesk | `17px / 22px` | 700 | `0em` | Room name, modal title, alert banner headline |
| `title.row` | DM Sans | `15px / 20px` | 700 | `0em` | Listener device name, discovered room row |
| `body.default` | DM Sans | `14px / 20px` | 500 | `0em` | Descriptions, privacy explanations |
| `body.caption` | DM Sans | `12px / 16px` | 500 | `0.01em` | Codec hints, mDNS subtitle, latency helper text |
| `label.button` | Space Grotesk | `13px / 16px` | 700 | `0.04em` | Pill CTAs (uppercase or title case) |
| `label.sticker` | Space Grotesk | `11px / 12px` | 700 | `0.06em` | Tilted sticker badges (uppercase) |
| `mono.metric` | JetBrains Mono | `13px / 16px` | 600 | `0em` | `-50 ms`, `+120 ms`, `49152`, `synco://...` |

---

## 4. Spacing, Radii & Stroke Rules

### 4.1 Spacing Grid (`4px` base / `8px` rhythm)
- **Screen horizontal padding:** `16px` (compact phone `360–412px`) / `20px` (standard+)
- **Vertical gap between major cards/sections:** `16px` (minimum `20px` between **Host a Room** and **Join a Room**)
- **Internal card padding:** `16px` (`20px` for hero/alert cards)
- **Item gap inside rows:** `10px–12px`
- **Bottom clearance above floating pill nav:** `88px`

### 4.2 Border Radii
- **Major cards (`Host`, `Join`, `Player`, `QR Pass`):** `20px`
- **Inner media / QR containers / mini tiles:** `14px`
- **Sticker badges (`BETA`, `LIVE`, `SYNCED`):** `8px`
- **Buttons, status chips, and bottom nav container:** `9999px` (full pill)

### 4.3 Borders & Elevation
- **Primary border:** `1.5px solid #1B1F27` (uniform on cards, sticker badges, primary pills, and bottom nav bar)
- **Internal section divider:** `1.25px solid #1B1F27` (e.g., between Coral header band and body of the Host card, or above compact footer strips)
- **Shadow policy:** Default is **flat** (`elevation: 0`). For high-priority tactile CTAs or tilted stickers, an optional **hard offset ink shadow** is permitted: `2px 2px 0px #1B1F27` (no blur!). Never use diffuse grey drop shadows.

---

## 5. Sticker Badge System

Playful neo-brutalist badges anchor Synco's identity and communicate real-time sync states.

| Badge | Fill | Text | Rotation | Placement & Meaning |
| :--- | :--- | :--- | :--- | :--- |
| `BETA` | `#1B1F27` | `#FCFBF7` | `-7°` | Top app bar beside `SYNCO` wordmark |
| `LOCAL` | `#A6EAD9` | `#1B1F27` | `+5°` | Indicates zero-internet LAN/Hotspot operation |
| `LIVE` | `#FF715B` | `#1B1F27` | `+6°` | Overlapping top-right of active Host card |
| `SYNCED` | `#A6EAD9` | `#1B1F27` | `-4°` | Overlapping active playback/listener sync card (Kalman locked) |
| `LOCKING` | `#FAF03E` | `#1B1F27` | `-5°` | Shown during 8-probe UDP clock convergence |
| `PRIVATE` | `#FAF03E` | `#1B1F27` | `+3°` | Ephemeral hotspot / no real passcode shared badge |
| `NEW` | `#BDB4F8` | `#1B1F27` | `-6°` | Newly discovered nearby mDNS room |

**Sticker construction rules:**
- Padding: `4px 10px` (compact `3px 8px`)
- Border: `1.5px solid #1B1F27`
- Corner radius: `8px`
- Max **1–2 tilted stickers per card** to keep the layout readable.

---

## 6. Synco Dashboard Structural Rules & Components

### 6.1 Top App Bar (Strict Rule)
- **Left:** Transparent **Synco SVG logo** (`docs/design/synco-logo.svg`, `30×30px`–`34×34px`, fill `#1B1F27`, **zero background rectangle**) + bold uppercase `SYNCO` wordmark (`Space Grotesk 700, 26–28px`) + small tilted dark `BETA` sticker (or mint `LOCAL` sticker when offline-ready).
- **Right:** Circular icon button (`38×38px`, `1.5px solid #1B1F27`, `#FCFBF7` fill) for Settings / Diagnostics (e.g., gear or avatar icon).
- **Prohibited:** **NO rectangular text input box, search bar, or `synco://` paste bracket in the top header.** Manual room link entry lives exclusively as a secondary fallback inside the **Join a Room** flow.

### 6.2 Section 1 — Host a Room Card (`Coral` + `Cobalt`)
Visually modeled after the reference's **Playlist Card** (bold colored header band separated by a `1.25px` ink rule over a crisp white body):
- **Header band (`#FF715B`):**
  - Left: Compact icon tile (`#DCE4FB` / `#FCFBF7` rounded `12px` square with broadcast/logo mark) + uppercase kicker `BROADCAST` + bold heading `HOST A ROOM`.
  - Right: Tilted `LIVE` or `PRIVATE` sticker badge.
- **Body (`#FCFBF7`):**
  - Status row showing **Ephemeral Private Hotspot** pill (`Auto-expires on end · No personal password`).
  - **Live QR Room Pass preview thumbnail** (compact ink-bordered white card with mini QR pattern + room code/pin chip).
  - Connected listeners counter chip (e.g., `2 Listeners` or `Ready · 0 Connected`).
  - Primary full-width pill CTA: **`Start Hosting`** (or **`Open QR Pass`** when active) in `accent.cobalt` (`#2D55D6`) with white text and `1.5px solid #1B1F27` border.

### 6.3 Section 2 — Join a Room Card (`Mint` + `Lavender`)
Clearly separated below **Host a Room** (`>= 20px` vertical gap) with a distinct cool-toned identity so users never confuse hosting and joining:
- **Header band (`#A6EAD9`):**
  - Uppercase kicker `LISTEN IN SYNC` + bold heading `JOIN A ROOM`.
  - Small tilted `NEW` sticker in `#BDB4F8` when nearby rooms are found.
- **Body (`#FCFBF7`):**
  - **Primary Action — `Scan Room QR`:** High-contrast pill button (`#1B1F27` fill, `#FCFBF7` text, QR viewfinder icon) with microcopy: `Auto-connects — no hotspot password needed`.
  - **Discovered Nearby Rooms (`_synco._tcp.` mDNS):** Stacked compact rows matching the reference's *Recently Played* list style:
    - Leading `36×36px` circle icon in `#BDB4F8` (`1.5px solid #1B1F27`) with play/headphones arrow.
    - Room name (bold) + Host subtitle (`LAN · 18 ms est.`).
    - Trailing compact signal/latency pill or quick-join chevron.
  - **Secondary Fallback Trigger:** Subtle outlined text-link button at the bottom of the card: `Paste synco:// link` (opens a compact bottom sheet/drawer — never a permanent top input box).

### 6.4 Host Active Room & Ephemeral QR Pass Spec (`screens/host-qr`)
- **Large Scannable QR Pass Card (`#FFFFFF`, `20px` radius, `1.5px solid #1B1F27`):**
  - Centered high-contrast dark QR matrix (`#1B1F27` on `#FFFFFF`, generous quiet zone).
  - Tilted yellow `PRIVATE` sticker overlapping the corner.
  - Room title + short numeric PIN in `JetBrains Mono`.
- **Ephemeral Hotspot Privacy Banner (`#FAF03E` alert style):**
  - Copy: **`Temporary Hotspot — No personal password shared`**
  - Subline: `Creates an isolated local room network. Closes automatically when you end the room.`
- **Connected Listeners + Earbud Latency Trim:**
  - Each listener row displays device name, Kalman sync pill (`LOCKED ±1.2 ms` in `#A6EAD9` or `LOCKING` in `#FAF03E`), and **Earbud Latency Trim** controls:
    - Range: `-500 ms` to `+500 ms`
    - Quick-nudge pills: `-50 ms`, `Reset (0 ms)`, `+50 ms`
    - Smooth cobalt active slider track with `1.5px` ink thumb
- **Footer Control:** Full-width outlined/coral **`End Room & Close Hotspot`** pill button.

### 6.5 Join via QR Scan Action Spec (`screens/join-scan`)
- **Camera Viewfinder Card (`20px` radius, dark charcoal background `#1B1F27`):**
  - Crisp corner bracket overlay in `#FAF03E` or `#A6EAD9` (rounded ends, `3px` stroke).
  - Subtle horizontal scan line accent.
  - Centered helper pill below frame: `Scan Host QR to auto-connect`.
- **Action Toggles / Fallbacks:**
  - Quick-switch pill: `Nearby Rooms (mDNS)` showing discovered list with instant tap-to-join.
  - Secondary trigger: `Enter synco:// link manually` opening a clean inline drawer with URI field (`synco://<host>:<port>?pin=<pin>`) and `Connect` pill CTA.
- **Privacy Reassurance Chip:** `Connects transiently · Never saves to your Wi-Fi list`.

### 6.6 Active Playback / Sync Status Mini Card
Modeled after the reference's **Music Player Card**:
- Rounded white card (`#FCFBF7`, `20px` radius, `1.5px solid #1B1F27`).
- Tilted `SYNCED` mint sticker (when Kalman converged) or `LOCKING` yellow sticker (during 8-probe burst).
- Compact room/source icon badge + `NOW SYNCING` label + current audio mode (`48 kHz · Opus 128k`).
- **Minimalist Equalizer Waveform:** Array of vertical rounded capsule bars (`3px` wide, `3px` gap, `8px–26px` height) — active/locked bars in `#2D55D6` (Cobalt), idle bars in `#C9CDD4`.
- Metric footer strip: `Buffer: 80 ms` | `Drift: ±0.12%` (within `±0.5%` clamp) | `Trim: 0 ms`.

### 6.7 Bottom Pill Navigation Bar
Modeled after the reference's **pill-shaped bottom icon nav**:
- Floating pill container (`height: 60px`, `border-radius: 9999px`, `1.5px solid #1B1F27`, `#FCFBF7` background, `16px` horizontal screen margin, `16px` bottom safe inset).
- **4–5 crisp minimalist stroke icons (`22×22px`, `1.75px` stroke):**
  1. `Home` (Dashboard)
  2. `Broadcast / Radio` (Host Room / QR Pass)
  3. `QR Scan` (Join Room / Scanner — can sit inside an ink or cobalt circle highlight)
  4. `Sliders / Audio` (Earbud Trim & Sync Metrics)
  5. `Settings` (Permissions, Codec, Diagnostics)
- Active tab uses a subtle `#DCE4FB` / `#FAF03E` pill highlight behind the icon or solid `#1B1F27` fill.

---

## 7. Motion & Interaction States

| Interaction / State | Visual Behavior |
| :--- | :--- |
| **Button press** | Scale `0.97` + collapse offset shadow from `2px 2px` to `0px 0px` (`90ms` spring) |
| **Kalman convergence (`LOCKING` → `SYNCED`)** | Sticker transitions `#FAF03E` → `#A6EAD9` with gentle `-5°` to `-4°` settle; waveform bars animate smoothly from muted gray to cobalt |
| **Earbud trim nudge (`-50 / +50 ms`)** | Numeric readout flashes cobalt briefly in `JetBrains Mono`; haptic tick |
| **Host hotspot auto-close** | Room card collapses cleanly back to idle Host state with muted toast (`Temporary hotspot closed`) |
| **Audio becoming noisy (`ACTION_AUDIO_BECOMING_NOISY`)** | Mini equalizer flattens to horizontal muted bars; status badge switches to `MUTED` |
| **Reconnect backoff (`500 ms`–`8 s`)** | Subtle pulsing lavender `RECONNECTING` chip inside the playback mini card |

---

## 8. Compose Multiplatform & Material 3 Mapping Notes

Map directly into `shared/src/commonMain/kotlin/com/synco/ui/theme/`:

```kotlin
// Color.kt
val PaperCanvas   = Color(0xFFF6F3EA)
val CardSurface   = Color(0xFFFCFBF7)
val PureWhite     = Color(0xFFFFFFFF)
val InkCharcoal   = Color(0xFF1B1F27)
val InkSecondary  = Color(0xFF525866)
val CoralHost     = Color(0xFFFF715B)
val CobaltAccent  = Color(0xFF2D55D6)
val LavenderJoin  = Color(0xFFBDB4F8)
val MintSynced    = Color(0xFFA6EAD9)
val StickerYellow = Color(0xFFFAF03E)

// Material 3 lightColorScheme mapping
private val SyncoLightColors = lightColorScheme(
    primary = CobaltAccent,
    onPrimary = PureWhite,
    secondary = CoralHost,
    onSecondary = InkCharcoal,
    tertiary = MintSynced,
    onTertiary = InkCharcoal,
    background = PaperCanvas,
    onBackground = InkCharcoal,
    surface = CardSurface,
    onSurface = InkCharcoal,
    surfaceVariant = Color(0xFFEFECE2),
    onSurfaceVariant = InkSecondary,
    outline = InkCharcoal,
)

// Borders & Shapes
val InkBorder = BorderStroke(1.5.dp, InkCharcoal)
val CardShape = RoundedCornerShape(20.dp)
val InnerTileShape = RoundedCornerShape(14.dp)
val StickerShape = RoundedCornerShape(8.dp)
val PillShape = RoundedCornerShape(percent = 50)
```

### Accessibility Checklist
- Minimum text contrast `>= 4.5:1` (`#1B1F27` on `#F6F3EA`, `#A6EAD9`, `#BDB4F8`, `#FAF03E`, and `#FF715B` all pass comfortably; `#FFFFFF` on `#2D55D6` passes).
- Minimum touch target `48×48dp` on all buttons, list rows, `-50 / +50 ms` trim buttons, and bottom nav icons.
- Respect `Modifier.navigationBarsPadding()` under the floating pill bottom nav bar.
- Avoid conveying sync state by color alone — always pair badge color with explicit uppercase text (`LOCKING`, `SYNCED`, `LIVE`, `MUTED`).

---

## 9. Asset References
- **Transparent Vector Logo:** `docs/design/synco-logo.svg` (8-fold radial emblem, `#1B1F27` fill, fully transparent canvas — no background `<rect>`).
- **QR & Ephemeral Hotspot Architecture:** `docs/design/qr-ephemeral-hotspot-note.md`.
