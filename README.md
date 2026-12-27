# BYO AI Glasses

**Bring your own AI to your Ray-Ban Meta glasses. No API key needed**: it works through Claude Code on your
own computer, on the Claude subscription you already have, with no per-token bills.

Press and hold the temple, ask out loud, hear the answer in the glasses. Interrupt it with a tap. Claude can see what you
see (one photo, when you ask), speaks your language, remembers the conversation, searches the web and, if you want,
controls Home Assistant.

| | | |
|---|---|---|
| ![Main screen](docs/img/idle.png) | ![A conversation](docs/img/talk.png) | ![Settings](docs/img/settings.png) |

Built with [Claude Code](https://claude.com/claude-code), based on [Tupo Vision](https://github.com/KeonyRus/tupo_vision) by
KeonyRus · *[По-русски](README.ru.md)*

> **This is an experiment.** Tested on one pair of Ray-Ban Meta Gen 1, a Pixel phone (Android) and a Linux server;
> the newer Meta Glasses only in the simulator of Meta's SDK.
> Not affiliated with Anthropic or Meta.

## How it works

```
glasses  ⇄ Bluetooth ⇄  Android phone  ⇄ Tailscale ⇄  your computer
mic, sound,             app: speech → text,           server + Claude Code
camera                  reads the answer aloud        on your Claude subscription
```

The server runs Claude Code, which signs in with your Claude Pro or Max plan; the plan's usual limits apply.
Questions and photos go to your computer and from there to Anthropic. Speech is recognised by your phone's own speech service.
If you pick a cloud voice (see [Voices](#voices)), the text of the answers also goes to its provider.

When something fails, you hear why: no connection, the glasses are not being worn, their battery is too weak for the
camera, they need an update.

Diagrams, what can be swapped for what, and what happens when something fails:
**[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)**.

## What you need, in short

| | |
|---|---|
| 👓 Glasses | Ray-Ban Meta (tested on Gen 1), firmware V130 or newer |
| 📱 Phone | Android 12+. **No iPhone app yet** — [what is possible](docs/IOS.md) |
| 🖥️ Computer | Linux, macOS or Windows with WSL2; switched on while you use the glasses |
| 💳 Claude | Pro or Max subscription |
| 🪪 Meta | a developer account **with identity verification** (ID and a selfie), 18+ |
| 🔒 Tailscale | the free plan is enough |

## Installation

1. Check that you have everything: **[docs/INSTALL.md](docs/INSTALL.md)**. Start there; it also covers the phone.
2. On the computer:
   ```bash
   git clone https://github.com/hellopl/byo-ai-glasses && cd byo-ai-glasses
   ./install.sh --check        # what is missing
   ./install.sh                # install the server
   ```
3. Paste the connection string printed by the installer into the app.

## At home

With Home Assistant (optional), Claude knows your rooms and devices and asks for a "yes" before touching what you marked as
protected. Two more things, both off until you turn them on in `server/.env`:

- `GLASSES_HA_DEVICE=1` makes the glasses a device in Home Assistant, through its MQTT integration: battery, worn or not,
  in the case, in a conversation. Remind yourself to charge them. The home can also
  speak in them: fire the event `glasses_say` with `id` and `text`, and the app says it if the glasses are worn; the event
  `glasses_said` tells how it went.
- `GLASSES_DIARY=1` keeps a diary of questions, answers and photos on your computer: open `http://address:8787/diary`.

## Reminders

"Remind me in twenty minutes to take the pizza out", "at six, to call school", "what reminders do I have?", "cancel the one
about school". Turn them on with `GLASSES_REMINDERS=1` in `server/.env`. The phrase is spoken in the glasses when they are
worn and **Long press starts a conversation** is on. Otherwise it goes to the phone, if you name a Home Assistant action for
that (`GLASSES_PUSH_ACTION`). One-time reminders only, so far.

## Updates

When a newer version is out, the app shows an **Update** button on the main screen: one tap downloads and installs it.
It looks at the [releases](../../releases) of this repository and at your own server, if you build the app yourself
(`scripts/deploy-apk.sh`). The first time, Android asks to allow the app to install updates.

## Languages

The app is in English and Russian. The conversation is in **any language** your phone can recognise and speak: pick it
in the app under the gear → **Voice** → **Conversation language**, and Claude answers in it.

## Voices

The answer starts to sound while the rest of it is still being written and voiced. Pick the voice in the app: the gear →
**Voice**.

| Voice | Where it works | Languages | Price |
|---|---|---|---|
| Phone | on the phone; also the fallback for all the others | whatever the phone has | free |
| [Silero](https://github.com/snakers4/silero-models) | on your computer, `./install.sh --voice` | Russian | free |
| Grok | xAI, needs a key: `XAI_API_KEY` in `server/.env` | about 20 | paid, with a monthly limit you set |
| Gemini | Google, through Home Assistant | many | a free key allows about 10 phrases a day |

Grok is written to xAI's documentation and tested with a stand-in server, not with a real key yet.

## Questions and problems

[Open an issue](../../issues/new/choose), in any language: a problem, an idea, a question, or just "I tried it". The app has buttons for it too, in its settings.
Issues are public: leave out personal details and never post your connection string.

## What is inside

- `android/` — the phone app (Kotlin, Jetpack Compose, Meta Wearables Device Access Toolkit 1.2.0).
- `server/` — the server (Node.js, no dependencies): `server.mjs` talks to Claude, `voice.mjs` voices the answers,
  `silero/` is the optional Russian voice.
- `scripts/device-check.sh` — the app's tests on an emulator: playback, photos from simulated glasses, pictures of every
  screen. GitHub Actions runs them on `claude/**` branches and by hand.

## Credits and license

The app started as a fork of [KeonyRus/tupo_vision](https://github.com/KeonyRus/tupo_vision) (MIT, © 2026 KeonyRus).
Thanks for the work on the glasses, the camera and the launch-through-music trick. The original description is in
[android/UPSTREAM_README.md](android/UPSTREAM_README.md). This project is licensed under [MIT](LICENSE). The Silero voice
model is downloaded separately and has [its own license](https://github.com/snakers4/silero-models); the Meta SDK is
subject to Meta's terms.
