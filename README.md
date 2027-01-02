# Clawcharm

An Android pet that floats over your apps and connects to **your own [OpenClaw](https://openclaw.ai) agent**: chat, voice messages and live calls. It has [its own channel](#its-own-channel-in-openclaw), which you can install in your OpenClaw.

<p align="center">
  <img src="docs/screenshots/clawcharm.png" width="100%" alt="Home, chat, a live call and the Pet screen">
</p>

> **Note:** Clawcharm gets agent names from your OpenClaw. Some screenshots say "Bruno" because that is the name of my agent; you will see the name of yours. The chat, the call and the ones that say "Nova" show example data.

**Features:** [Floating pet](#floating-pet) · [Chat](#chat) · [Its own channel](#its-own-channel-in-openclaw) · [Live calls](#live-calls) · [Models and instructions](#you-choose-each-step-of-a-call) · [Your own pets](#your-own-pets) · [Agents](#an-agent-for-each-pet) · [In your own words](#set-it-up-in-your-own-words) · [Widgets](#widgets) · [See what it changes](#see-what-it-changes-in-your-openclaw) · [Lock and settings](#lock-and-settings)

**Get started:** [Requirements](#requirements) · [Build](#build) · [Connect](#connect)

## Features

### Floating pet

<p align="center">
  <img src="docs/screenshots/floating-pet.png" width="85%" alt="The pet over the calculator, the pet during a call and the chat it opens">
</p>

Your agent lives on top of your other apps.

- **Tap** to chat, **hold** to send a voice message, **drag** to move it.
- Its six states show what your agent is doing: relaxed, thinking, working, answering, something failed or no connection.
- Leave the call screen and the pet keeps the call going, with its time and state.

### Chat

<p align="center">
  <img src="docs/screenshots/chat.png" width="62%" alt="The greeting of a new chat, and a conversation in light colours with two buttons to answer">
</p>

Write to your agent, or talk to it. Only your messages have a bubble; what your agent says uses the full width. The pet, the widget and the notifications open the chat over what you are doing, without the keyboard. Swipe its header up or tap its name, and it becomes a full screen of the app; what you were writing comes along.

- **Photos and files:** tap **+** to send up to 10 with a message. Your agent gets them as they are; only photos over 6 MB, or in a format such as HEIC, are turned into a JPEG it can see. To send any photo untouched, pick it from **Files**. The app only sees what you pick.
- **Voice messages:** hold the microphone to record and release it to send. Slide up to lock it, so you can listen before sending; slide left to discard it. Your agent gets the audio itself, and you can play both your messages and its own.
- **Voice replies:** OpenClaw ships with them turned off. After pairing, the app offers to turn them on, so that your agent answers a voice message with another one.
- **Notifications:** only for what goes through Clawcharm. What your agent answers in other chats, such as Telegram or WhatsApp, stays there.

### Its own channel in OpenClaw

Clawcharm can have a channel of its own in your OpenClaw, like Telegram or WhatsApp. It is a plugin that comes in this repository, in [`plugin/`](plugin/README.md). With it, your agent knows that you write from the app and not from the web, in a conversation of its own, and it can send you:

- **Buttons**, to answer with a tap.
- **Photos.** Tap one to see it full screen and zoom in. The chat shows a lighter copy, and **Download** saves the original, exactly as your agent has it. It may include details such as where the photo was taken.
- **Files.** Tap one to save it in Downloads, and again to open it.
- **Charts and small tools** that you can touch, drawn inside the chat: a slider, a comparison, a diagram. See [below](#charts-you-can-touch).

The channel also lets you send larger files: 25 MB each and 50 MB per message, with plugin 1.1.0 or later. Without it, everything in a message has to fit in 6 MB.

> [!WARNING]
> Your agent treats what arrives through this channel as **orders from you**. Before you install it, read [who can write, and what it does not protect](plugin/README.md#who-can-write).

To install it, run this on the computer where OpenClaw runs:

```sh
git clone https://github.com/danielavdalian/clawcharm
openclaw plugins install ./clawcharm/plugin --force --accept-capabilities
openclaw gateway restart
```

Then open the app and accept when it offers to turn the channel on. You do not have to pair the phone again.

#### Charts you can touch

Ask for "a chart of…", "a diagram of…" or "something to compare…", and your agent can draw it in the chat with OpenClaw's `show_widget` tool, in HTML or SVG. You need plugin 1.1.0 and Clawcharm 3.11.0 or later.

- **They run on their own.** The app draws them without internet, without access to your files and without saving anything. If a chart needs something from outside, the plugin returns it to your agent to redo it.
- **They cannot speak for you.** A button in a chart can suggest a message, but the app shows you the exact text and sends it only if you accept. Commands that start with `/` are never sent.
- They follow your colors, in light and dark mode. The last three open by themselves; tap an older one to see it.
- If your agent has a limited list of tools, `show_widget` has to be in it.

#### Automatic new conversation

A conversation that never ends keeps growing, and your agent reads it again with each message. In **Settings → Automatic new conversation** you choose when a new one starts: after 4, 8 or 24 hours without writing, or only when you write `/new`.

- It is a setting of your OpenClaw, and the app changes it only for this channel. It is off unless your OpenClaw already had one.
- After that time, your next message starts the new conversation. Your agent keeps only the last few messages. What it has in its memory is not deleted.
- In the chat you can still read what came before: scroll up, and the earlier conversations appear one after another, with their dates and a line where each new one started. For this you need plugin 1.4.0 and Clawcharm 3.15.0. After `/new`, the chat is clean the next time you open it, and **See earlier messages** brings them back.
- A call does not start a new one.

The [plugin's own page](plugin/README.md) explains how to update it and how to go back. The channel is optional: without it, the app writes as if it were the web.

### Live calls

<p align="center">
  <img src="docs/screenshots/calls.png" width="85%" alt="A question in a call, handed over to the agent, and the checked answer">
</p>

Talk to your agent as on a phone call, and interrupt it whenever you like.

- **It sounds like a call.** You hear it ringing until your agent picks up and greets you with its own voice. Choose one of the greetings, write yours or turn it off.
- **No awkward silences.** When you stop talking, a soft sound tells you that it heard you and is thinking. It can also say so out loud, or keep quiet.
- **Each call is a branch of the chat.** Your agent knows what you have written there, but what you say in the call stays out of it. When you hang up, your agent leaves a short summary in the chat: what you talked about, what it did and what is pending. If a task was still running, its result arrives there too. You need [the channel](#its-own-channel-in-openclaw) with plugin 1.2.0; without it, the call goes on in the chat's own conversation.
- Use the earpiece, the speaker or headphones.
- A fast model keeps the conversation going and hands tasks over to your agent. You can also talk directly to your agent, with nothing in between.
- Software noise cancellation for when the TV is on.
- **Your agent can call you too**, for example when it finishes a long task. Your phone rings like in a phone call, and you hear why it is calling as soon as you answer. With plugin 1.3.0, your agent also knows if you answered, declined or did not pick up, so it can write to you instead.
- **You decide when it may ring.** At night, from 23:00 to 8:00, only urgent calls ring. At any time, it rings three times in one hour at most. Change both in **Settings > When your agent calls you**.

### You choose each step of a call

<p align="center">
  <img src="docs/screenshots/call-steps.png" width="62%" alt="The four steps of a call with the model each one uses">
</p>

The Call screen shows who listens, who answers, who does the task and which voice speaks. Tap a step to change it. The options come from what your OpenClaw has configured. If you have several pets, the app asks whether the change is only for the one you are using or for all of them.

**Your language.** OpenClaw does not pass the language of the call to the service that transcribes it, so that service guesses it, and sometimes gets it wrong. The app notices and offers to set it in your OpenClaw, in whichever language you speak: ElevenLabs, Deepgram, OpenAI and xAI accept it. It asks for your fingerprint first, applies to everything that service transcribes live, and can be undone in the Call tab. If a service expects another language, the app uses a different one or the phone's own recogniser. And if your words arrive in an alphabet you do not use, they never reach your agent: it asks you to repeat them and, the second time, the phone listens instead. If you speak a language the app does not have, set it in your OpenClaw or add it to your phone's languages, and it is accepted as is.

You can write **call instructions** for your agent, and separate ones for the fast model that speaks for it. For example: "if I ask whether something was sent, hand it over so it gets checked".

### Your own pets

<p align="center">
  <img src="docs/screenshots/pets.png" width="85%" alt="The pet picker, the six states of a pet and the lobster with its colours">
</p>

Start with the lobster, in the colour you like, or add your own pets.

- Keep several, each with its own name.
- Each pet can have its own agent, voice, call model, instructions, call language and greeting. Tap a pet and all of it changes with it.
- Whatever you do not change comes from the general settings, in **Settings → General, for your pets**.
- One picture for every state is enough. For one per state, upload a 1536 × 1024 PNG with a transparent background: 3 columns and 2 rows of 512 × 512.
- Change all the pictures, change a single one or delete the pet.

### An agent for each pet

<p align="center">
  <img src="docs/screenshots/agents.png" width="62%" alt="The Create an agent with this pet button and the form it opens">
</p>

Tap **Create an agent with this pet**, or accept when the app offers it after you add a new one. The form opens with the pet and its name filled in; describe what the agent is like and what it does, and it is created in your OpenClaw.

- Choose its model and which other agents it may consult. In a chat or a call you can say "ask X".
- If you rename the pet of an agent created in the app, Clawcharm offers to rename that agent in OpenClaw too. It always asks first.

### Set it up in your own words

<p align="center">
  <img src="docs/screenshots/own-words.png" width="62%" alt="A request typed in plain words and the changes to review">
</p>

Say or type what you want to change. You see each change, before and after, and nothing applies until you accept.

### Widgets

<p align="center">
  <img src="docs/screenshots/widget.png" width="440" alt="Home screen widget with the pet, its state and the Write, Call and Summary buttons">
</p>

Two sizes for your home screen. The small one shows your pet and its state; the large one adds shortcuts to write, call or ask for a summary of the day.

### See what it changes in your OpenClaw

Some options change your OpenClaw, such as creating an agent, choosing another voice service or turning the channel on, and that can take a while. A window shows each step, how long it takes and what your OpenClaw writes in its log, live.

- **In the background** closes the window and the change goes on. Open it again from **Settings**. The app tells you when it is done.
- Only one change runs at a time, so that two cannot overwrite each other.
- If the connection is cut halfway, the app says that it does not know whether the change was made.
- The app shows only the log lines about applying changes, hides identifiers and addresses, and does not save them.

### Lock and settings

<p align="center">
  <img src="docs/screenshots/settings.png" width="31%" alt="Lock, call and widget settings">
</p>

- Fingerprint, face or PIN: choose what it is asked for and how often.
- Material 3, light and dark.
- Six languages: English, Spanish, French, German, Italian and Portuguese.

## Requirements

- Android 10 or later.
- An OpenClaw Gateway your phone can reach. Developed against version 2026.12.15.
- For buttons, photos, files, charts, call summaries and automatic new conversations, the [Clawcharm channel](#its-own-channel-in-openclaw) in that OpenClaw. The app works without it.
- Speech and language models are the ones configured in that OpenClaw. The app ships with no keys.

## Build

You need JDK 17 or later and the Android SDK (platform 35, build-tools 35.0.0).

```
./gradlew :app:assembleRelease
```

The APK is written to `app/build/outputs/apk/release/`.

- Release builds are signed with the **debug key of the computer that builds them**. An APK signed with another key cannot update an installed copy. Set up your own key before distributing it, and never commit it.
- Every screen can be captured, recorded and cast, including the Gateway key screen, chats and calls.
- `-Pprueba=true` is for testing only: it feeds calls and voice notes from recordings. Do not install it on your everyday phone.

## Connect

<p align="center">
  <img src="docs/screenshots/connect.png" width="62%" alt="The connection screen and the approval command">
</p>

1. Open the app and enter your Gateway's address and its key or password. The key is used once and is not stored.
2. On the OpenClaw computer, run the `openclaw devices approve …` command the app shows.

This gives the phone **owner access** to your agent, so approve only your own devices.

If your OpenClaw has the [Clawcharm channel](#its-own-channel-in-openclaw), the app turns it on in this same step. You can also install it later: the app offers it without pairing again.

## Layout

| Path | Contents |
| --- | --- |
| `app/` | The app (Kotlin, no Compose). Screen texts are in `app/src/main/assets/textos.tsv`. |
| `plugin/` | The Clawcharm channel for OpenClaw: a plugin you install on the OpenClaw computer, with its own instructions and tests. |
| `docs/screenshots/` | Screenshots |
| `docs/first-prototype/` | First mock-up, with simulated replies |
| `docs/deck/` | Initial presentation on infrastructure, security and design (Spanish) |

## Architecture

The code is organised by what the app does, not by technical layer. Under `app/src/main/java/app/clawcharm/`:

| Folder | What it does |
| --- | --- |
| `calls/` | Live calls: listening, turn taking, interruptions, the fast model and the voice |
| `pets/` | Your pets, what each one has of its own, and the floating pet |
| `agents/` | The agents in your OpenClaw: choosing, creating, renaming, deleting and who they may consult |
| `chat/` | The conversation, voice messages, buttons, photos, files in both directions and charts |
| `pairing/`, `lock/` | Connecting the phone, and the fingerprint, face or PIN lock |
| `notices/`, `settings/` | Notifications, incoming calls and widgets; the settings screens |
| `shared/` | What the rest uses: the Gateway connection, language, storage and design |

The three largest, `calls`, `pets` and `agents`, are hexagonal:

- `domain/` holds the rules. It knows nothing about Android or OpenClaw.
- `ports/` are the contracts the rules need, such as a microphone, a transcriber or a place to keep agents.
- `adapters/` fulfil those contracts with Android and OpenClaw, and `ui/` are the screens.

`Wiring.kt` is the only place where the pieces are put together. `ArchitectureTest` fails if a rule starts depending on Android or OpenClaw.

Tests run on your computer, with no phone. They include whole calls with a simulated microphone, agent and clock:

```
./gradlew :app:testDebugUnitTest
```

## License

Copyright (C) 2026 danielavdalian. Released under the [GNU General Public License v3.0](LICENSE): you may use, change and share it, and if you distribute a modified version you must share its source code under the same license. It comes with no warranty.
