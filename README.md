# Clawcharm

An Android pet that floats over your apps and connects to **your own [OpenClaw](https://openclaw.ai) agent**: chat, voice messages and live calls.

![Clawcharm](docs/screenshots/clawcharm.png)

<p align="center">
  <img src="docs/screenshots/5-floating-pet.png" align="middle" width="228" alt="The pet floating over the calculator app">
  &nbsp;&nbsp;
  <img src="docs/screenshots/7-widget.png" align="middle" width="440" alt="Home screen widget showing the pet, its state and the Write, Call and Summary buttons">
</p>

> **Note:** Clawcharm gets agent names from your OpenClaw. The screenshots say "Bruno" because that is the name of my agent; you will see the name of yours.

## What it does

- **Floating pet.** Tap to chat, hold to send a voice message, drag to move. Its six states show what your agent is doing.
- **Live calls** with your agent that you can interrupt, on earpiece, speaker or headphones. Your agent can call you too.
- **You choose each step of a call**: who listens, who answers quickly, who does the task and which voice speaks, from what your OpenClaw offers.
- **Talk directly to your agent** in calls, or keep a fast model in between for small talk.
- **Call instructions for each agent**, and separate ones for the fast model that speaks for it. For example: "if I ask whether something was sent, hand it over so it gets checked".
- **Create a new agent** in your OpenClaw by describing it, and choose which other agents it may consult. In a chat or a call you can say "ask X".
- **Set it up in your own words.** Say what to change and review it before it applies.
- **Your own pets.** Keep several, each with its own name, and every agent remembers its pet. Upload a PNG (1536 × 1024, 3 × 2 cells of 512 × 512, transparent background).
- **Two home screen widgets**, fingerprint/face/PIN lock, Material 3, dark mode and six languages (English, Spanish, French, German, Italian, Portuguese).

## Requirements

- Android 10 or later.
- An OpenClaw Gateway your phone can reach. Developed against version 2026.12.15.
- Speech and language models are the ones configured in that OpenClaw. The app ships with no keys.

## Build

You need JDK 17 or later and the Android SDK (platform 35, build-tools 35.0.0).

```
./gradlew :app:assembleRelease
```

The APK is written to `app/build/outputs/apk/release/`.

- Release builds are signed with the **debug key of the computer that builds them**. An APK signed with another key cannot update an installed copy. Set up your own key before distributing it, and never commit it.
- `-Psecure=false` is for testing only: it allows screenshots of protected screens. Do not install it on your everyday phone.

## Connect

1. Open the app and enter your Gateway's address and its key or password. The key is used once and is not stored.
2. On the OpenClaw computer, run the `openclaw devices approve …` command the app shows.

This gives the phone **owner access** to your agent, so approve only your own devices.

## Layout

| Path | Contents |
| --- | --- |
| `app/` | The app (Kotlin, no Compose). Screen texts are in `app/src/main/assets/textos.tsv`. |
| `docs/screenshots/` | Screenshots |
| `docs/first-prototype/` | First mock-up, with simulated replies |
| `docs/deck/` | Initial presentation on infrastructure, security and design (Spanish) |

## License

Copyright (C) 2026 danielavdalian. Released under the [GNU General Public License v3.0](LICENSE): you may use, change and share it, and if you distribute a modified version you must share its source code under the same license. It comes with no warranty.
