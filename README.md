# ADhils Fitness

Personal fitness app for Android and iPhone. Shared Kotlin/Compose UI, private storage on the phone, on-device camera analysis (MediaPipe on Android, Apple Vision on iPhone), an AI assistant that works over any internet connection once its service is set up, and optional sync to your own home server. See [offline use, sync and privacy](docs/offline-sync-and-privacy.md) for what works where.

Download the Samsung APK and checksum from [GitHub Releases](https://github.com/ksrdhilip/adhils-fitness/releases). Sign in to the account with access to this private repository. Release notes describe tested behavior and remaining device validation.

## Quick start

You can use the app without an account, a server or AI. Steps 1 and 2 are enough for workouts, food, water, sleep and the camera coach. Steps 3 and 4 add the AI assistant.

### 1. Install the app

**Android:** follow [Build Android](#build-android), or install the APK from the releases page above.

**iPhone** (iOS 17 or later): you need a Mac with Apple silicon, Xcode, and Android Studio with its SDK, because the shared code is built with the same tools. From the project folder:

```bash
./scripts/bootstrap.sh --skip-model
```
```bash
./scripts/build.sh :shared:linkDebugFrameworkIosArm64 :shared:linkDebugFrameworkIosSimulatorArm64
```
```bash
xcodebuild -create-xcframework \
  -framework shared/build/bin/iosArm64/debugFramework/shared.framework \
  -framework shared/build/bin/iosSimulatorArm64/debugFramework/shared.framework \
  -output shared/build/XCFrameworks/debug/shared.xcframework
```
```bash
open iosApp/iosApp.xcodeproj
```

In Xcode, open the `iosApp` target's **Signing & Capabilities**, choose your own team and change the bundle identifier to one of yours. Then pick your iPhone or a simulator and press **Run**. To build again after changing the shared code, delete `shared/build/XCFrameworks/debug/shared.xcframework` first and repeat the last three steps. Apps signed with a free Apple account stop opening after 7 days; run them from Xcode again and your data stays.

### 2. Set up your profile

Open the app and answer the questions about your goal, body and equipment. Then log something on **Today**, or start the suggested workout. Everything is saved on the phone first and works offline.

### 3. Run the home backend (optional)

The home backend runs on your own computer. It passes AI requests to Google Gemini and stores anything you choose to sync. These steps are for macOS and have been used with Python 3.12.

1. Install its Python packages. Some are large, and InsightFace may need Xcode's command line tools to build.

   ```bash
   python3.12 -m venv .venv_faceswap
   ```
   ```bash
   .venv_faceswap/bin/pip install -r backend/requirements.txt
   ```

2. Create a `.env` file with a random access key. This leaves an existing `.env` alone.

   ```bash
   [ -e .env ] || (umask 077; printf 'BACKEND_SECRET_KEY=%s\n' "$(openssl rand -hex 32)" > .env)
   ```

   Git ignores this file. Keep a safe copy of the key: stored photos and synced records can't be read without it.

3. For AI, open `.env` in a text editor and add a line `GEMINI_API_KEY=` followed by your own key from Google AI Studio. Google may charge for its use.

4. Start the backend. Replace `YOUR_COMPUTER_ADDRESS` with your computer's address on your home network, shown in its network settings.

   ```bash
   BACKEND_HOST=YOUR_COMPUTER_ADDRESS ./scripts/run_backend.sh
   ```

   The first start may download a face model for the optional picture feature. Leave the window open and the computer awake. Use a trusted network only, and don't forward the port from your router.

5. In a second window, check that it answers:

   ```bash
   curl http://YOUR_COMPUTER_ADDRESS:8000/health
   ```

   `Unauthorized` is the right answer here: the backend is running and wants its key. `Backend secret is not configured` means the key is missing or shorter than 32 characters.

### 4. Connect the app and turn on AI (optional)

**iPhone on the same network:** run this on the Mac, from the project folder:

```bash
swift scripts/pairing_code.swift
```

Scan the code with the Camera app, open the link, check the address and tap **Connect**. Allow local network access if iOS asks. The code contains your access key, so don't share it, and clear the window afterwards.

**Android, or without the code:** in **Settings → Home server**, enter the address and the key, then tap **Test & Connect**. An Android phone needs an HTTPS address. See [Local backend](docs/backend-and-media.md#local-backend) for that and for emulator addresses.

**Home server** now says "Connected". AI stays off until you allow it, separately for each use, in **Settings → AI assistant**:

- **AI assistant for questions and plans** is for the coach. Ask it something in **Workout → Coach**.
- **Analyse food photos** is for calorie estimates. Then use **Food photo** on **Today** or **Nutrition**. Estimates can be wrong, and you can edit or undo them.

What you allow goes through your backend to Google Gemini. With the **AI service address** empty, the app uses the home backend for AI, so this works only while the phone can reach it. AI meal ideas and nutrition label photos aren't available through the home backend.

**AI away from home** needs a separate service that you deploy and pay for in your own Google Cloud account. This repository has the code but no running service. Start with [cloud-ai/README.md](cloud-ai/README.md).

**Sync** is separate from AI and off by default. Choose what to copy under **Settings → Personal sync**.

## What this preview implements

- Separate profiles: preferences, exclusions, workouts, measurements, routines, chats, progression, and unfinished workouts.
- Workout generation for home equipment, experience, goal, time, energy and soreness. Transparent progression from actual completed sets and RPE.
- Sets/reps/weight/hold logging, warm-up tagging, notes, previous performance, rest timer, exercise substitutions, workout summaries and saved routines.
- Daily suggestion with rest days, based on goal, confirmed equipment, exclusions and recovery. It can be changed or skipped before anything starts.
- Today screen with one-tap water glasses, food photo logging, sleep diary, habits and the day's workout suggestion.
- Food diary with 9,353 USDA foods and 213 estimated recipes offline, in 39 languages, calories and macros, your own targets, trends, saved meals and recipes, barcode and label entry.
- Activity coach: on-device suggestions from your logged training, with the evidence and dates behind each. Nothing changes without your confirmation.
- Automatic camera counting for goblet and bodyweight squats, dumbbell Romanian deadlift, shoulder press, push-up, dumbbell and hammer curls, plus timed holds. Other exercises use manual counting. Counts return to an editable form before saving.
- Exercise instructions, placement illustrations, and optional personal demonstration videos selected on the device.
- Exercise trends, workout history, body-weight records, weekly coach review and reviewed reductions to active-workout sets.
- Optional sync to your own home server, off by default and chosen for each kind of data. Encrypted backup export exists in the core code but has no screen yet.
- Dark, light and system themes; bottom navigation on phones and a navigation rail on larger displays.

This is a personal preview, not a reproduction of another app's proprietary videos, branding or database. Social features, advanced periodization and trainer administration remain future work.

## Build Android

Prerequisites: Android Studio's installed JDK 21, Android SDK platform/build-tools 36 and the verified Gradle 8.11.1 distribution. `scripts/bootstrap.sh` (macOS/Linux) and `scripts/bootstrap.ps1` (Windows) are separate, reviewable download steps using official Gradle and Google model URLs. Builds do not invoke them automatically.

macOS / Linux:
```bash
./scripts/bootstrap.sh
./scripts/build.sh
```

Windows PowerShell:
```powershell
./scripts/bootstrap.ps1
./scripts/build.ps1
```

This runs core tests and debug APK assembly. Run Android lint with `./scripts/build.sh :app:lintDebug`. The script uses the existing Android Studio runtime and a project-local Gradle cache. The `.tmp` directory supplies Java's local socket files to avoid packaged-app TEMP redirection on Windows.

Samsung APK output: `app/build/outputs/apk/debug/app-arm64-v8a-debug.apk`. The separate `app-x86_64-debug.apk` is for the test emulator. Transfer the ARM64 file to your own phone/tablet and open it to install the preview. Android may request permission for the specific app opening the APK to install unknown apps; do not disable Play Protect. Future builds must use the same signing key to update existing data.

## Navigation

Actual emulator captures: [Today](docs/screenshots/today-phone.png), [workout logging](docs/screenshots/workout-phone.png), and [camera fallback on x86](docs/screenshots/camera-phone.png). These use test profiles. Live camera inference requires the Samsung ARM64 build.

Five tabs: **Today**, **Workout**, **Nutrition**, **Rest** and **Devices**. Settings and profiles are at the top of every tab. Coach, Exercises & history, and Body & recovery open from Workout.

## Local AI companion (macOS & Windows)

> The current app has no screen that connects to this companion. The code and instructions are kept for reference.

The companion uses the installed Node 24+ runtime and Codex CLI. No cloud server or paid API is required for workout logging or camera tracking. ChatGPT mode uses an official Codex App Server client with its own local login; the computer must stay awake. Subscription availability and limits still apply.

```bash
cd companion
npm ci --ignore-scripts --registry=https://registry.npmjs.org
node src/cli.mjs setup
node src/cli.mjs login
node src/cli.mjs serve --host YOUR_PRIVATE_IPV4
```

`setup` uses the installed OpenSSL executable to create a local TLS identity. It restricts `companion/.state` (`0700`/`0600` on macOS/Linux; ACLs for the current user, SYSTEM and Administrators on Windows). It does not install services, change antivirus settings, alter execution policy or open firewall ports.

Open `companion/.state/pairing.html` locally. On Android, choose **Settings → Scan PC pairing QR** (or Paste invitation). Each invitation expires after five minutes and works once; restart the companion to generate a new one. Pair phone and tablet separately. The app pins the TLS certificate fingerprint from the invitation. It will refuse a changed certificate until paired again.

Use your trusted private network. If your OS asks about network access, limit it to your private network. Do not forward the companion port from your router. Default `serve` binds only to loopback for local testing; specify your computer's private IPv4 to connect a physical device.

```bash
node src/cli.mjs status
node src/cli.mjs devices
node src/cli.mjs revoke DEVICE_ID
```

API providers are optional. Save a key interactively on your computer; do not paste it into the mobile app or source files:

macOS / Linux:
```bash
./scripts/credential.sh Set openai
./scripts/credential.sh Set claude
```

Windows PowerShell:
```powershell
./scripts/credential.ps1 -Action Set -Name openai
./scripts/credential.ps1 -Action Set -Name claude
```

macOS login Keychain or Windows user encryption protects stored API keys. Run the companion as the same user account that saved them. The internal `Read` action is for the companion process only; it emits a decrypted key to its pipe and must not be run in a visible terminal.

## Budget and data

- One SQLite journal enforces a shared **$5 per UTC calendar month** API budget across profiles and paired devices. ChatGPT subscription mode has no API charge in this journal.
- A paid request reserves $0.10 before dispatch. Supported request sizes/output limits keep its estimated maximum below this reservation at the pinned model rates. Successful usage reconciles the reservation; unknown or failed outcomes keep it, conservatively.
- The same device/profile/request ID is never automatically billed twice. Incomplete requests after a crash retain their reservation. No automatic provider fallback or paid retry occurs.
- The budget covers requests through this companion only, not other uses of your API account, taxes or future provider price changes. Review provider prices before changing model IDs or prices. Deleting the journal resets its records; keep it backed up on the PC.
- The companion sends only the selected profile, prompt, active workout and bounded recent history, including up to eight recent chat messages, to the selected AI provider. It does not receive video frames. Replies and request hashes are stored locally for retry handling; device tokens are stored as hashes.
- The app persists a validated `ProfileStore` snapshot atomically. Profile selection and updates are serialized. AI replies retain their originating profile; restoring/clearing data invalidates in-flight replies.
- Backup uses AES-256-GCM with PBKDF2-HMAC-SHA256, random salt/nonce, and authenticated format header. It transfers all profiles. Import requires password and replacement confirmation. Personal video URIs and companion credentials do not transfer.

## Camera limits and validation

Rep counts, hold time and optional movement cues are experimental 2D estimates. They do not establish spinal alignment, injury risk or safe lifting loads. Movement cues default off; enable the preview in Settings if you want to evaluate it. Synthetic tests verify counting state transitions, visibility interruptions and pauses; they do not validate real human posture accuracy.

Google's MediaPipe 0.10.26 Android package contains only an ARM64 native vision library. The x86 emulator build therefore offers a clear manual-logging fallback instead of camera inference. Camera permission, model initialization and tracking performance must be checked on the Samsung devices with the ARM64 APK. Model initialization runs off the UI thread and library-loading errors have a manual fallback.

Use side view for RDL, squat, push-up and plank; face the camera for standing press. Keep required joints visible and use a stable support. If tracking is lost the counter pauses, and incomplete rep phases are discarded. Correct counts before saving. Stop a movement that causes pain.

Before relying on coaching, validate on **both S22 and Tab A9+**: supported variations, front/back camera, bright/dim rooms, full-body framing, clothing/background changes, partial reps, pauses, camera denial, rotation, app backgrounding and a 15-minute thermal/performance run. Compare counts with manual annotations. Do not label cues clinically validated.

## Tests and source trust

```bash
./scripts/build.sh
node --test companion/test/*.test.mjs
python3 scripts/verify_downloads.py
```

Android dependencies resolve from Google Maven, Maven Central and Gradle's plugin repository. The companion's only direct npm dependency is pinned `qrcode` 1.5.4, installed with lifecycle scripts disabled and locked integrity hashes. The model comes from Google's versioned MediaPipe model storage. See `docs/SECURITY_REVIEW.md` for the prior Defender incident and evidence; no blanket malware-free guarantee is made.

Primary implementation references: [MediaPipe Android](https://ai.google.dev/edge/mediapipe/solutions/vision/pose_landmarker/android), [CameraX analysis](https://developer.android.com/media/camera/camerax/analyze), [Codex App Server](https://learn.chatgpt.com/docs/app-server), [OpenAI model pricing](https://developers.openai.com/api/docs/models/gpt-5-mini), [Claude structured outputs](https://platform.claude.com/docs/en/build-with-claude/structured-outputs), [Gradle checksums](https://gradle.org/release-checksums/).
