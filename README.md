# Screen Translate

Android app that translates whatever is on your screen from a Quick Settings tile.

Pull down the panel → tap **Translate screen** → the panel closes, the page is captured, and it comes back with English painted over the foreign text, plus a blue **"Translated from Chinese → English"** banner at the top.

- Tap the banner (or **Original**) to flip between translated and original.
- Tap any piece of text to see the original and translation in the bottom panel, where you can select and copy it.
- **Copy** puts the whole translation on the clipboard.
- Back, **✕**, tapping the tile again, or switching app closes it.

Everything runs on the phone (Google ML Kit). The first time a language is used, its pack downloads once (~30 MB); after that it works offline.

## Build

1. Open this folder in Android Studio (Ladybug or newer) and let Gradle sync.
2. Plug in the phone with USB debugging on and press **Run**, or use **Build → Build APK(s)**.

Needs Android 12 or newer.

## First-time setup on the phone

1. Open **Screen Translate** → **Open accessibility settings** → *Downloaded apps* → **Screen Translate** → turn on.
   - Greyed out / "Restricted setting"? That's Android protecting sideloaded apps. Tap **Open app info** → ⋮ (top right) → **Allow restricted settings**, then try again.
2. Tap **Add "Translate screen" tile**, or add it by hand from the edit (pencil) button in the pull-down panel.
3. Xiaomi / HyperOS: in App info, set **Autostart** on and **Battery saver → No restrictions** so MIUI doesn't kill the service.

## How it works

| File | Job |
|---|---|
| `TranslateTileService` | The Quick Settings tile. |
| `TranslateAccessibilityService` | Closes the panel, takes the screenshot (no "start recording?" prompt), runs the translation, closes the overlay on app switch. |
| `ScreenTranslator` | ML Kit OCR (Chinese / Japanese / Korean / Latin, auto-picked), language detection, on-device translation. |
| `OverlayController` + `TranslationView` | Draws the translated page with the "Translated from…" banner and the bottom panel. |
| `MainActivity` | Setup screen and settings (target language, source script). |

## Limits

- Apps that block screenshots (banking, some video apps) come back black and show "this app blocks screenshots".
- It translates what's visible right now; scroll and tap the tile again for more.
- OCR picks up text in images too (like the banners in shop apps), but very stylised fonts can be misread.
