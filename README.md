# Hunter

Simple Android browser built with a `WebView`. Google is the default search engine.

## Download

**[Download Hunter.apk](https://github.com/Mahabul29/Hunter/releases/download/latest/Hunter.apk)**

All builds: [Releases page](https://github.com/Mahabul29/Hunter/releases/tag/latest)

## Features

- Built-in ad blocker (`AdBlocker.kt`): weekly StevenBlack and HaGeZi pop-up lists, blocks ad redirects and pop-ups, asks before a page opens another app by itself, blocks ad/tracker requests, hides ad boxes on pages, and strips and skips YouTube ads. YouTube changes its ads often, so this part may need updates from time to time
- Own start page with a Speed Dial (`app/src/main/assets/home.html`): long-press a tile to edit or delete it, "Add" tile or the menu button to add sites, 5 colour themes. Change the starting tiles in `DEFAULTS` inside that file
- Address bar: type a URL or a search term (non-URL text searches on Google)
- Tabs: tab button (bottom bar, shows the tab count) opens a grid of page previews; long-press it for a new tab. Links that open in a new window become tabs, unwanted pop-ups are blocked
- Bottom bar: Search (jumps to the address bar and opens the keyboard), Home, Tabs, Settings. Go back with the phone's back button or gesture; Forward is in Settings. Reload/stop sits next to the address bar
- Settings sheet: ad blocker on/off, desktop site, Picture-in-Picture, Add to Home screen (uses the site's logo as the icon, opens like a standalone app with no address bar or URL), share page, clear cookies and cache
- Desktop site mode: desktop user agent plus a desktop-width layout
- Picture-in-Picture: play a video fullscreen and press Home, it shrinks into a floating window
- History and Downloads screens (long-press an entry to delete it)
- Search engines: Google, Bing, DuckDuckGo, Brave, Yahoo
- Home screen search widget, set as default browser, About page
- Site settings: JavaScript, cookies, images, pop-ups, autoplay, location, camera, microphone
- Appearance (light/dark/system, text size) and languages (English, Hindi, Bengali, Assamese)
- Loading progress bar and pull-to-refresh
- Downloads (Android DownloadManager), file upload, fullscreen video
- Opens `tel:`, `mailto:` and app links in other apps
- Can be set as the default browser (handles http/https links)

## Get the APK (no computer needed)

1. Push to `main`. GitHub Actions builds the app automatically (Actions tab -> "Build APK").
2. When the run is green, open the **Releases** tab -> **Hunter (latest build)** -> download `Hunter.apk`.
3. Install it on your phone (allow "install unknown apps" for your browser/file manager).

Every build is signed with the same key, so a new APK installs over the old one.

## Customize

| What | Where |
| --- | --- |
| Home page, search engine | `HOME_URL` in `MainActivity.kt`, `ENGINES` in `Prefs.kt` |
| App name | `app/src/main/res/values/strings.xml` |
| Colors | `app/src/main/res/values/colors.xml` |
| Icon | `app/src/main/res/drawable/ic_launcher_foreground.xml` |
| Package id | `applicationId` in `app/build.gradle.kts` |

## Notes

- Google sign-in may be blocked inside any WebView-based browser. Normal Google search works fine.
- The signing key in `app/hunter-debug.keystore` is for personal use. For a Play Store release, create your own private keystore.
