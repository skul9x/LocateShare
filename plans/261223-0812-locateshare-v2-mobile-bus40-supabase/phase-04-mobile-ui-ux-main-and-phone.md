# Phase 04: Mobile UI/UX (`MainActivity` & `PhoneActivity`)

**Status:** ✅ Completed  
**Dependencies:** [phase-01-supabase-performance-and-reliability.md](phase-01-supabase-performance-and-reliability.md), [phase-03-oneplus13r-overlay-service-and-shared-launcher.md](phase-03-oneplus13r-overlay-service-and-shared-launcher.md)  
**Previous Phase:** [phase-03-oneplus13r-overlay-service-and-shared-launcher.md](phase-03-oneplus13r-overlay-service-and-shared-launcher.md)  
**Next Phase:** [phase-05-settings-ux-upgrade-and-docs.md](phase-05-settings-ux-upgrade-and-docs.md)

---

## Objective

Redesign `MainActivity` and `PhoneActivity` into a cohesive **Material 3 AMOLED Dark** mobile experience with **Android 15 edge-to-edge** inset compliance (`systemBars`, `displayCutout`, `ime`), one-handed **thumb-zone ergonomics** tailored for tall `6.78"` `19.8:9` phones (OnePlus 13R), direct Floating Bus 40 launching with dual-station quick selection, and a complete manual clipboard paste-and-send workflow when `PhoneActivity` is opened directly.

---

## Scope

- **In scope:**
  - Shared Material 3 AMOLED Dark color, surface, and theme tokens (`colors.xml`, `themes.xml`, `values-night/themes.xml`, `strings.xml`, and lightweight vector drawables/shapes).
  - `MainActivity.kt` and `res/layout/activity_main.xml`.
  - `PhoneActivity.kt` and `res/layout/activity_phone.xml`, plus a pure-JVM testable URL extraction/validation helper shared with `SettingsActivity` in Phase 05.
- **Out of scope:**
  - `CarActivity` layout or styling changes.
  - `SettingsActivity` layout modernization (Phase 05).
  - Floating Bus 40 overlay internals (Phase 03).

---

## Requirements

### Functional
1. **Unified Material 3 AMOLED Dark System & Edge-to-Edge:**
   - Establish a consistent dark AMOLED surface palette (deep dark background, tonal elevated card surfaces, high-contrast text, crisp accent colors matching Bus 40 amber and LocateShare primary accents) applied across both `MainActivity` and `PhoneActivity`.
   - Enable Android 15 edge-to-edge (`enableEdgeToEdge()`) in both Activities and apply `WindowInsetsCompat` padding covering `systemBars()`, `displayCutout()`, and `ime()` so no header, action button, or text field is obscured by the centered punch-hole, status bar, gesture bar, or software keyboard.
2. **`MainActivity` Thumb-Zone Mobile Dashboard:**
   - **Upper area (glanceable):** Compact app header and a **Bus 40 Quick Status Card** displaying live overlay state (running / off) and currently selected station (`BV K Hà Nội — 176` or `Aeon Mall Long Biên — 1816`), with one-tap station quick-select chips.
   - **Lower thumb-reachable zone (primary actions):** Prominent Material action cards/buttons (`≥ 52–56dp` height) for:
     - Launching, refreshing, or switching the **Floating Bus 40** overlay via the shared Phase 03 launcher using the chosen station.
     - Navigating to **Phone Mode** (`PhoneActivity`) and **Car Mode** (`CarActivity`).
   - Replace the legacy `RadioGroup` auto-launch selector with a Material 3 segmented toggle (`MaterialButtonToggleGroup`: `Không` | `Điện thoại` | `Xe hơi`), preserving exact `LocateSharePrefs` `"default_mode"` (`"none"`, `"phone"`, `"car"`) persistence and auto-launch behavior.
   - Provide clean thumb-friendly shortcuts to **Settings / Favorites** (`SettingsActivity`) and **View Logs** (retaining existing log viewer and copy-to-clipboard functionality).
3. **`PhoneActivity` Dual-Flow Experience (Share-to-Send + Direct Open):**
   - **Incoming `ACTION_SEND` (`text/plain`) Share Flow:** Preserve instant Google Maps share handling (extract URL, parse place name or resolve `maps.app.goo.gl` redirects asynchronously off the main thread, submit to Supabase using Phase 01's optimized client) with polished AMOLED dark progress/success/error feedback (eliminating the jarring `#F5F5F5` light screen flash).
   - **Direct-Open Manual Workspace:** Replace the empty placeholder screen with a usable one-handed workspace featuring:
     - A Material `TextInputLayout` + input field for entering/pasting a Google Maps URL with a one-tap **Paste from Clipboard** action, plus an optional place-name input (auto-populated when parsing shared text or left empty for fallback).
     - A prominent **Send to Car** button with input validation, loading feedback, and duplicate-submit protection.
     - A prominent **Floating Bus 40** trigger button wired to the shared Phase 03 launcher so users who auto-launch into Phone Mode can open Bus 40 directly without switching screens.
     - Clean navigation back and quick access to `SettingsActivity`.

### Non-Functional
- **Ergonomics & Accessibility:** All interactive controls must maintain at least `48dp × 48dp` touch targets and provide clear `contentDescription` labels for TalkBack.
- **Responsive Scroll Safety:** Wrap tall mobile content in inset-aware scrolling containers so smaller screens and landscape/IME states never clip primary buttons.
- **Pure-JVM Testability:** Isolate URL extraction/validation logic and Bus 40 launcher trigger seams so they are testable without Robolectric or live networking.

---

## Constraints

- **Preserve Auto-Launch Preference Contract:** Keep `SharedPreferences` file name `"LocateSharePrefs"`, key `"default_mode"`, and values `"none"`, `"phone"`, `"car"` unchanged.
- **Preserve Share Intent Contract:** Do not alter `PhoneActivity`'s `AndroidManifest.xml` `ACTION_SEND` intent filter or break `LocationParser` integration.
- **Do Not Touch `CarActivity`:** Leave `activity_car.xml` and `CarActivity` styling/behavior untouched (beyond Phase 01 & Phase 03 updates).
- **View-Based Material 3 Only:** Do not introduce Jetpack Compose or heavy UI dependencies; build with existing `com.google.android.material:material:1.12.0`, `androidx.activity:1.9.3`, and `androidx.constraintlayout:2.2.1`.

---

## Dependencies

- [phase-01-supabase-performance-and-reliability.md](phase-01-supabase-performance-and-reliability.md) (optimized Supabase client, bounded timeouts, `LocationParser` pooling).
- [phase-03-oneplus13r-overlay-service-and-shared-launcher.md](phase-03-oneplus13r-overlay-service-and-shared-launcher.md) (shared `Bus40OverlayLauncher`, station preference/status state).

---

## Acceptance Criteria

- [x] Both `MainActivity` and `PhoneActivity` share a cohesive Material 3 AMOLED Dark theme with `enableEdgeToEdge()` and `WindowInsetsCompat` (`systemBars`, `displayCutout`, `ime`) handling; `#F5F5F5` light flash in `PhoneActivity` is completely eliminated.
- [x] `MainActivity` arranges primary actions in the lower thumb-zone, displays a live Bus 40 quick-status card with `BV K (176)` / `Aeon (1816)` quick-select controls, uses `MaterialButtonToggleGroup` for auto-launch persistence, and provides quick access to Settings and Logs.
- [x] Floating Bus 40 can be launched (with station selection and full permission UX) directly from both `MainActivity` and `PhoneActivity` via the shared launcher.
- [x] `PhoneActivity` supports both automatic `ACTION_SEND` sharing and direct manual paste-and-send (clipboard paste, URL validation, loading state, duplicate-submit guard).
- [x] All existing unit tests continue to pass with zero regressions.

---

## Comprehensive File-Based Test

**Test File (1 file only):** `app/src/test/java/com/skul9x/locateshare/MobileMainAndPhoneUiTest.kt`

### Required Verification Scenarios
1. **`activity_main.xml` Material 3 & Thumb-Zone Verification:** Parse XML to confirm dark AMOLED theme/background, Bus 40 quick-status & launch control, station quick-select chips (`BV K` / `Aeon`), `MaterialButtonToggleGroup` auto-launch selector, Phone/Car actions, Settings & Logs shortcuts, and compliant touch-target sizing (`≥ 48dp`).
2. **`activity_phone.xml` Dark Theme & Dual-Flow Verification:** Parse XML to confirm dark AMOLED background (explicitly asserting absence of `#F5F5F5`), `TextInputLayout` URL input with clipboard paste affordance, send button, progress/status views, and Floating Bus 40 trigger.
3. **Edge-to-Edge Inset Wiring Check:** Verify `MainActivity.kt` and `PhoneActivity.kt` invoke `enableEdgeToEdge()` and handle `WindowInsetsCompat` (`systemBars`, `displayCutout`, and/or `ime` as appropriate).
4. **URL Extraction/Validation & Shared Launcher Seams:** Verify shared URL parsing/validation accepts valid Google Maps HTTP/HTTPS URLs and `ACTION_SEND` multi-line shares, rejects blank or invalid non-URL text without submitting, and verifies Bus 40 launch/station selection triggers delegate through the shared launcher seam on both mobile screens.
