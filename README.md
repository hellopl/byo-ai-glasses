# BYO AI Glasses

**Bring your own AI to your Ray-Ban Meta glasses. No API key needed**: it works through Claude Code on your
own computer, on the Claude subscription you already have, with no per-token bills.

Press and hold the temple, ask out loud, hear the answer in the glasses. Interrupt it with a tap. Claude can see what you
see (one photo, when you ask), speaks your language, remembers the conversation, searches the web and, if you want,
controls Home Assistant.

Built with [Claude Code](https://claude.com/claude-code), based on [Tupo Vision](https://github.com/KeonyRus/tupo_vision) by
KeonyRus · *[По-русски](README.ru.md)*

> **This is an experiment.** Tested on one pair of Ray-Ban Meta Gen 1, a Pixel phone (Android) and a Linux server.
> Not affiliated with Anthropic or Meta.

## How it works

```
glasses  ⇄ Bluetooth ⇄  Android phone  ⇄ Tailscale ⇄  your computer
mic, sound,             app: speech → text,           server + Claude Code
camera                  reads the answer aloud        on your Claude subscription
```

The server runs Claude Code, which signs in with your Claude Pro or Max plan; the plan's usual limits apply.
Questions and photos go to your computer and from there to Anthropic. Speech is recognised by your phone's own speech service.

Diagrams, what can be swapped for what, and what happens when something fails:
**[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)**.

## What you need, in short

| | |
|---|---|
| 👓 Glasses | Ray-Ban Meta (tested on Gen 1) |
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

## Languages

The app is in English and Russian. The conversation is in **any language** your phone can recognise and speak: pick it
in the app under Voice → Conversation language, and Claude answers in it.

## Questions and problems

[Open an issue](../../issues/new/choose), in any language: a problem, an idea, a question, or just "I tried it". The app has buttons for it too, at the bottom of the screen.
Issues are public: leave out personal details and never post your connection string.

## What is inside

- `android/` — the phone app (Kotlin, Meta Wearables Device Access Toolkit).
- `server/` — the server (Node.js, no dependencies). `server/silero/` — an optional natural voice, Russian only.

## Credits and license

The app started as a fork of [KeonyRus/tupo_vision](https://github.com/KeonyRus/tupo_vision) (MIT, © 2026 KeonyRus).
Thanks for the work on the glasses, the camera and the launch-through-music trick. The original description is in
[android/UPSTREAM_README.md](android/UPSTREAM_README.md). This project is licensed under [MIT](LICENSE). The Silero voice
model is downloaded separately and has [its own license](https://github.com/snakers4/silero-models); the Meta SDK is
subject to Meta's terms.
