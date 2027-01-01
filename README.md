# Iñaki Android

Native Android client for the [Iñaki](https://github.com/alberto2112/inaki) agent harness. Chat with your agents from your phone, over one or several servers, with live updates.

## Highlights

- **Several servers, one app.** Pair the phone with each harness and switch between them with draggable tabs.
- **Live chat.** Replies, thinking and tool calls stream in as they happen (SSE), with automatic reconnection that picks up where it left off.
- **Persistent and ephemeral sessions.** Keep sessions on the server, or open an ephemeral one whose history only lives on the device.
- **Voice, files and media.** Send voice notes and attachments, browse each chat's media library, and play audio replies one after another, even hands-free.
- **A page per agent.** Each agent has its own screen with an avatar you choose, what the server says about it, and which phone tools it may use.
- **The phone as a tool.** An agent can notify you, ask for your location, find a contact, take a photo or a screenshot, send an SMS, or watch the SMS of a number you approve and answer them. Every tool is off until you turn it on for that agent, with an SMS policy and a journal of what was used.
- **The computer as a tool.** From the desktop app, on macOS and Linux, an agent can run commands on your computer or take a screenshot of it, once you turn each one on for that agent. It asks before each one unless you say otherwise, and keeps a journal.
- **Artifacts.** Interactive pages an agent sends (`.iart`) open inline or full screen in a locked-down WebView. You can also open `.iart` files from other apps.
- **Share into a chat.** Send text, images and files from any app to one of your agents.
- **Backups for operators.** From an agent's page, choose agents and parts and receive the server's export ZIP in that agent's Inbox.
- **Works offline.** Read your history without a connection; unread messages open where you left off.
- **Built for comfort.** Slash command suggestions, copyable code blocks, tool call details and settings grouped by category.

## Screenshots

<p align="center">
  <img src="docs/screenshots/sessions.png" width="260" alt="Session list with unread counts">
  <img src="docs/screenshots/chat.png" width="260" alt="Chat with a table and an inline artifact">
  <img src="docs/screenshots/tools.png" width="260" alt="Chat with a code block from an agent">
</p>
<p align="center">
  <img src="docs/screenshots/library.png" width="260" alt="Media library">
  <img src="docs/screenshots/agent.png" width="260" alt="Agent page with phone tools">
  <img src="docs/screenshots/mini-player.png" width="260" alt="Session list with the audio mini player">
</p>

All data shown is made up.

## Tech stack

Kotlin, Jetpack Compose and Material 3. Requires Android 10 (API 29) or later.

The project has four modules:

- `core`: the typed `/v1` client and the domain logic, with no Android UI.
- `shared`: what the apps have in common: storage, stores and screen logic. Nothing of Android.
- `android`: the Compose app for Android, with its own [release notes](android/CHANGELOG.md).
- `desktop`: the Compose app for the desktop, with its own [release notes](desktop/CHANGELOG.md). It runs on macOS and on Linux; Windows only has its tests for now.

## Build

You need JDK 21, and the Android SDK for the Android app. Without the SDK, the build leaves `android` out.

```bash
./gradlew :android:assembleDebug
```

The APK is written to `android/build/outputs/apk/debug/`. To install it on a connected device:

```bash
./gradlew :android:installDebug
```

Open the desktop app:

```bash
./gradlew :desktop:run
```

It keeps its data apart from the packaged app's. To build that one, signed with your Apple Development certificate so the Keychain keeps recognising it after each build:

```bash
./gradlew :desktop:signedApp
```

The app is written to `desktop/build/signed/`. Quit it before building it again.

### Installers

Each system makes its own, for its own kind of processor. The version is `packageVersion`, in `desktop/build.gradle.kts`.

On a Mac with Apple silicon:

```bash
./gradlew :desktop:macInstaller
```

It writes `desktop/build/Inaki-<version>-arm64.dmg`, with the signed app to drag to Applications. It builds the signed app again: quit it before, if it is open from there. It is not notarized by Apple: a Mac that downloads it blocks it until its owner allows it in System Settings, Privacy & Security.

On Debian, Ubuntu and the like, x64 or arm64:

```bash
./gradlew :desktop:packageDeb
```

It writes `desktop/build/compose/binaries/main/deb/inaki-desktop-<version>-linux-<processor>.deb`. Install it with `sudo apt install ./<file>`, which also brings what it needs, but for a keyring (GNOME Keyring, KWallet…), which most desktops have. If you have the 1.0.0, quit it and remove it first with `sudo apt remove inaki`: the package had another name.

On Arch and the like:

```bash
./gradlew :desktop:packagePacman
```

It writes `desktop/build/compose/binaries/main/pacman/inaki-desktop-<version>-linux-<processor>.pacman`. Install it with `sudo pacman -U <file>`, which brings what it needs in the same way.

The app is in the menu as Inaki, and in the terminal as `inaki-desktop`, which also takes `--help` and `--version`. `inaki` alone is the command of the gateway.

To build either package you need:

- Node.js 22 in the `PATH`.
- A JDK from [Adoptium](https://adoptium.net). The one of Ubuntu leans on libraries that Debian does not have.
- `bsdtar`, only for the one of Arch: Arch has it, and on Debian and Ubuntu it is in `libarchive-tools`.

GitHub makes the x64 ones, and tries them on Ubuntu, Debian and Arch, each time the packaging, the icon or a dependency changes. They stay for 14 days in the run of the [Linux installer](.github/workflows/linux-installer.yml) workflow, which can also be started by hand.

Run the tests:

```bash
./gradlew :core:test :shared:test :desktop:test :android:testDebugUnitTest
```

## Using it

1. Start an Iñaki harness with the gateway listener (`listeners.gateway`) and declare `channels.gateway` on each agent the app should reach.
2. On the harness, create your user and get a registration token: `inaki users add <id> --operator --qr`, or `inaki users token <id> --qr` for an existing user. The token works once and lasts 24 hours.
3. Open the app, add the server, and scan the QR or paste the token. The QR shown by the harness's browser first run also carries the server address: scanning it adds and pairs the server in one step, with nothing to type.

## Demo

<p align="center">
  <img src="docs/screenshots/demo.gif" width="360" alt="Walkthrough: sessions, tool calls, a chat, audio playback and the library">
</p>

## License

Copyright 2026 © Alberto Hernández.

Licensed under the [Apache License 2.0](LICENSE). You may use, build, modify and share this project. If you redistribute it or a derivative work, keep the copyright notice and the [NOTICE](NOTICE) file, and state which files you changed, so the original source stays credited.
