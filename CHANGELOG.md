# Changelog

All notable changes to Frank are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/); versions match the
release tags and follow [Semantic Versioning](https://semver.org/).

## [Unreleased]

### Added

- **Multiple portions when adding a food** - the product portion dialog now
  takes a count alongside the chosen portion weight, shows the multiplied total
  weight and nutrients, and adds that many separate food rows when confirmed
  (search and barcode scan both share it); auto-generated meal descriptions
  fold repeated food names into one counted entry. SemVer impact: MINOR (new
  user-visible functionality).
- **Cold-start splash** - the system starting window now shows Frank's real
  launcher mark on the deep-forest ground (`Theme.Frank.Splash`, backported to
  API 29-30 through `core-splashscreen`), then hands straight to the app as
  soon as the first frame is ready. SemVer impact: MINOR (new user-visible
  startup appearance).

### Changed

- **Launcher icon** - refined the three-leaf Frank icon with cleaner geometry,
  a deeper forest ground and a lime, chartreuse and warm ivory leaf ramp;
  themed icons use the positive leaf silhouette. SemVer impact: PATCH
  (cosmetic asset change, no behavior change).
- **Launcher and notification icons** - adopted the v7 safe-margin macro mark:
  the three-leaf outer radius is trimmed to 31dp for a full 2dp reserve inside
  the adaptive safe zone while the 10.5 hole, 5.8 channels and 2.6/1.2 fillets
  keep small-size legibility; the leaves keep their intentional 50/30/20 macro
  sectors and a matching three-leaf notification small icon replaces the legacy
  single leaf. Website, store icon and social share image use the same mark;
  the store feature graphic is rebuilt in the landing-page style around the
  mark, the "Your day, told straight." headline and the Diary, Household,
  Coach and Health Connect tags. SemVer impact: PATCH (cosmetic asset change,
  no behavior change).
- **Reminder notifications** - reminder notifications no longer show action
  buttons: tapping the notification body performs the action (meal logging for
  meal reminders, a quick water log for water reminders, the check-in form, or
  the chat draft for one-shots). Snooze is removed; a configured meal prompt
  still appears in the notification body. SemVer impact: PATCH (notification
  behavior change).
- **Reminders cleanup** - the evening reminder and weekly summary reminders are
  removed from the reminders screen, notifications, coach tools and settings;
  their retired notification channels are deleted and old armed alarms are
  cancelled on the first schedule pass. A one-time reminder that has fired
  disappears from an open reminders screen immediately. SemVer impact: MINOR
  (user-visible reminder groups removed).

### Fixed

- **Body measurements** — a single weigh-in now centres the BMI card and keeps
  the "log one more entry" hint separated from it; the weight summary no longer
  repeats the single reading as a 7-day average, and the Statistics panel stays
  hidden until a second logged day exists. Later statistics appear only when
  their data supports them (forecasts need a real span and slope, averages need
  multiple days, flat min/max ranges and the redundant "Best" streak caption
  drop out; every remaining tile shows at once with no Show all step).
  Measurement history group headers now lead with the year ("2026 December") and
  rows use compact numeric dates in the locale's order ("12/24 · 6:00 PM",
  "24.12 · 18:00"). SemVer impact: PATCH (UX bug fix, no data change).
- **Store listing and license notices** — removed the nonexistent home-screen
  widget claim from the store listing (the live data cards are chat widgets),
  dropped trailing periods from the short descriptions, linked the privacy
  policy directly, added the project copyright/GPL notice and MIT notices
  for the JTokkit, SLF4J API and Checker Framework qualifier components.
  SemVer impact: PATCH (listing, documentation and notice metadata only; no
  behavior change).
- **Auto-backup notifications** — background backup notifications now respect
  the app notification toggle and the Android 13+ notification permission and
  fail safely instead of throwing. SemVer impact: PATCH (notification fix).
- **Chat-turn notification** — now uses Frank's notification icon and its own
  "Coach replies" channel name instead of the system chat icon and the in-app
  title. SemVer impact: PATCH (notification appearance fix).

## [0.0.1] - 2026-12-22

First public release.

### Added

- **Nutrition diary** — meals with calories and macros, water, body
  measurements, weight trends with smoothing, projections and streaks; daily
  goals and limits (fiber, sugar, caffeine); favorite foods and frequent foods.
- **Household (Kitchen in the Health tab)** — menu plan, plan-driven shopping
  list and recipes in one place.
- **Coach chat** — bring your own model provider (any OpenAI-compatible
  endpoint, Anthropic, Gemini or a local model). Transparent, editable prompt
  context blocks, inspectable coach memory, live Compose data widgets in the
  conversation, and a Settings **AI features** master switch that turns every
  AI surface off.
- **Health Connect** — opt-in reads for steps, sleep, exercise, calories,
  heart rate, weight, body composition, hydration, cycle and vitals; opt-in
  export of weight, hydration, body fat and nutrition. Includes the in-app
  privacy rationale.
- **Reminders** — meal, water, evening-review, weekly-digest and measurement
  reminders, each on its own notification channel, with snooze, pause-until,
  exact-alarm permission fallbacks and boot/timezone re-arming.
- **Encrypted backup and restore** — manual full backup with a password,
  scheduled automatic backups with Android Keystore–protected credentials,
  CSV export and import (MyFitnessPal, Cronometer with idempotent dedupe), and
  PDF diary export.
- **Widgets and shortcuts** — home-screen daily progress widget, `frank://app/…`
  deep links and a `log_weight` launcher shortcut.
- **Onboarding and personalization** — seven-page first-run wizard (You, Body,
  Food, Goals, AI, Appearance, Welcome), editable profile and avatar, palettes,
  AMOLED dark mode and wallpaper colors.
- **Localization** — English and Russian, with Android 13+ per-app language
  support and a 12L-and-below backport.
- **Privacy-first architecture** — local Room + DataStore storage, no accounts,
  no servers, no analytics and no advertising. Network access is limited to
  user-configured LLM providers, Open Food Facts lookups and Android speech
  recognition (on-device recognizer preferred).
- **Material 3 Expressive UI** — Compose-only screens, adaptive layouts and the
  documented motion system.
- **Distribution** — signed GitHub Releases for Obtainium and direct install,
  signed pre-release builds for `main` pushes (release commits skipped), and
  F-Droid listing metadata.

[Unreleased]: https://github.com/Vijorich/frank/compare/0.0.1...HEAD
[0.0.1]: https://github.com/Vijorich/frank/releases/tag/0.0.1
