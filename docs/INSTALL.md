# Installing BYO AI Glasses

*[По-русски](ru/INSTALL.md)*

Allow about 30 minutes, plus Meta's identity verification (how long that takes is up to Meta). **Start with it.**

- [Before you start](#before-you-start)
- [Step 1. Meta: developer mode](#step-1-meta-developer-mode)
- [Step 2. Computer: the server](#step-2-computer-the-server)
- [Step 3. Phone: the app](#step-3-phone-the-app)
- [Step 4. Launch with a long press](#step-4-launch-with-a-long-press)
- [Troubleshooting](#troubleshooting)
- [Updating, security, uninstalling](#updating)

## Before you start

Go through the whole list: if something is missing, the rest will not work.

### Glasses and phone
- [ ] **Ray-Ban Meta** paired with the **Meta AI** app. Tested on Gen 1. Gen 2, Oakley Meta and others are supported by
      Meta's SDK but have not been tested with this app.
- [ ] **Glasses firmware V130 or newer, Meta AI V302 or newer**: required by SDK 1.2.0, which the app is built with.
- [ ] **A phone with Android 12+** and Google services. An iPhone will not do:
      [why, and what is possible](IOS.md).
- [ ] **Spotify** on the phone, used only as a "button": a long press on the glasses starts it, and the app notices.
      No paid plan needed.

### Accounts
- [ ] **Meta Wearables Developer Center with identity verification.** Since 9 December 2026 developer mode
      [cannot be turned on](https://wearables.developer.meta.com/docs/develop/verification/) without it. An individual
      needs a photo ID and a selfie, age 18+. One verified person gets one test Meta account.
- [ ] **A country on [Meta's list](https://www.meta.com/help/ai-glasses/4961066940605960/)**: elsewhere the SDK does not
      work fully.
- [ ] **A Claude subscription**, Pro or Max. Questions from the glasses count against its usual limits. Use your own.
- [ ] **Tailscale**, free: <https://tailscale.com>. A private network between the phone and the computer, also away
      from home.

### Computer
Anything that stays on while you use the glasses: an old laptop, a mini PC, a home server.

| What | How to check | Where to get it |
|---|---|---|
| Linux, macOS or Windows + WSL2 | | Windows: `wsl --install` |
| Node.js 20+ | `node --version` | <https://nodejs.org> |
| Claude Code | `claude --version` | `curl -fsSL https://claude.ai/install.sh \| bash` |
| Signed in to Claude | `claude auth status` | `claude auth login` |
| Tailscale | `tailscale ip -4` | <https://tailscale.com/download>, then `sudo tailscale up` |
| git | `git --version` | |
| Python 3.10–3.13 and 2 GB of disk | `python3 --version` | only for the natural Russian voice |

On Windows all of this goes **inside WSL2**, including Tailscale.

> Tested on Linux only. Autostart on macOS and WSL2 is written but untried; bug reports are welcome.

## Step 1. Meta: developer mode

1. Sign up at the [Wearables Developer Center](https://wearables.developer.meta.com) and pass
   [identity verification](https://wearables.developer.meta.com/docs/develop/verification/) (IDV). Assign the test account
   there too: the one you are signed in with in Meta AI on the phone.
2. Put the glasses on. In **Meta AI** open **Settings → App Info** and tap the version number **5 times**.
3. Turn on **Developer Mode** and confirm. If you see **Device Access Toolkit → Install** next to it, install it.
   The glasses must be charged above 10%.

## Step 2. Computer: the server

```bash
git clone https://github.com/hellopl/byo-ai-glasses
cd byo-ai-glasses
./install.sh --check        # changes nothing, shows what is missing
./install.sh                # install
```

The installer checks the requirements, creates a password (token), sets up autostart, asks Claude a test question and
prints a **connection string** like `http://100.x.y.z:8787#token`. To see it again: `./install.sh --connect`.

You need not choose a language here: Claude answers in the one you speak. If that is Russian, `./install.sh --voice` adds a natural voice (~1 GB) instead of the phone's. A paid xAI key (`XAI_API_KEY` in `server/.env`) adds Grok voices in about 20 languages. In other
languages the phone's own voice is used.

✅ **Done when you see** `✓ Claude replies: …`.

## Step 3. Phone: the app

1. Install **Tailscale** from Google Play, sign in with **the same account** as on the computer, turn it on.
2. Download `byo-ai-glasses.apk` from this repository's **Releases** page and open it. Android will ask to allow
   installs from the browser; allow it.
3. Open **BYO AI Glasses** → **Grant permissions**: Bluetooth and microphone.
4. The gear → **Claude** → the **Server** field → paste the connection string →
   **Check connection**. A notes app or a password manager is a handy way to get the string to the
   phone; a public chat is not.
   ✅ You should see **Server responds**.
5. Put the glasses on → **Link glasses through Meta AI** → confirm in Meta AI.
6. Want to talk in a language other than your phone's? The gear → **Voice → Conversation language**.
7. Tap **Talk** and ask something. The first time, Meta AI asks about the camera: choose
   **Always allow**, otherwise launching from the temple will not work.

✅ **Done when** you hear the answer in the glasses.

## Step 4. Launch with a long press

1. In **Meta AI**: glasses settings → **Tap and hold** → **Music → Spotify**.
2. In **BYO AI Glasses** → the gear → **Launch from the temple** → **Grant notification access**. The app does not read notifications: Android simply does not reveal that Spotify has started
   otherwise. Is the switch greyed out? Settings → Apps → BYO AI Glasses → ⋮ → **Allow restricted settings**.
3. With the glasses on, turn on **Long press starts a conversation**.
4. Android settings → Apps → BYO AI Glasses → Battery → **Unrestricted**, so that the system does not close the app.
   On the same page turn off **Manage app if unused**: otherwise Android may take the permissions away if you rarely open
   the app itself.

✅ **Done when** a long press with the phone locked gives a beep and Claude listens.

## How to use it

| Say | What happens |
|---|---|
| any question | a short spoken answer |
| "take a photo…", "what do I see" | the glasses take a photo and Claude answers about it; in other languages Claude works it out itself, a little slower |
| "think deeper…" (English or Russian) | a smarter model answers, more slowly |
| "remember that…" | saved to memory on your computer |

**To interrupt**, tap the temple briefly while Claude speaks: it goes silent and listens. A long press usually does not reach the
phone during a conversation. While Claude is listening, a press ends the conversation and a short tap does nothing. After 10 seconds
of silence after an answer (20 seconds before the first question) the conversation ends by itself.

**The sounds**: one low note, the press has arrived; **two rising notes, speak now**, the microphone is open; one high note,
the question is taken; two falling notes, the conversation is over.

**You may pause mid-sentence**: for 1.5 seconds after your question the app goes on listening, and if you continue, Claude
answers the whole of it (**Let me finish the phrase** in the settings).

The conversation is in the language of your phone or the one picked in the gear → **Voice → Conversation language**. The interface is
in English and Russian: the gear → **App language** (Android 13+; on Android 12 it follows the phone).

## Troubleshooting

Start on the computer: `./install.sh --check`.

| What you see | What to do |
|---|---|
| Developer Mode will not turn on | identity verification is not finished, or Meta AI is not signed in with the test account |
| "Error while opening link" when linking | turn Developer Mode off and on |
| **Check connection** times out | Tailscale on the phone is off or uses another account; the computer is asleep |
| **Wrong token** | paste the string from `./install.sh --connect` again |
| No beep, Spotify plays | open the app once; check **Launch from the temple** and notification access |
| **No access to the microphone** | open the app on the phone: after a restart Android withholds the microphone in the background |
| **The glasses are not giving me the microphone**, answers come from the phone | turn Bluetooth off and on; put the glasses in the case for half a minute |
| No photo | Claude says why. If the app shows **Update in Meta AI**, tap it: the glasses need a newer Device Access Toolkit. Otherwise charge the glasses; **restart them**: after updating to v128 the camera may stop working, a [known Meta bug](https://wearables.developer.meta.com/docs/develop/dat/knownissues/) |
| The phone's voice instead of the natural one | `./install.sh --voice`; the natural voice speaks Russian only |
| Claude does not hear or speak your language | install that language for speech recognition and for the voice in Android settings (search for "text-to-speech" and "speech") |
| The server does not start | Linux: `journalctl --user -u byo-ai-glasses -n 50`; macOS: `server/server.log` |

Still stuck? [Open an issue](../../../issues/new/choose), in any language, or use **Report a problem** in the settings of the app.

## Updating

```bash
git pull && ./install.sh
```
The app: install the new APK over the old one and open it once. If you build the APK in your own fork (the **Actions**
tab), run `./scripts/signing-key.sh` once first, or updates will not install over the old version.

## Server settings

They live in `server/.env` (all options are described in `server/.env.example`); then run `./install.sh --restart`.

- **Home Assistant:** `HA_URL` and `HA_TOKEN`; Home Assistant needs the Model Context Protocol Server integration.
  Claude sees only the devices exposed to Assist. Heating, locks, relays and the like are changed only after you say "yes"
  (in English, Russian and a dozen European languages; add your own word in `GLASSES_YES`).
- **About your home:** any text in `server/local/home.md` is added to Claude's instructions.

## Security

- The connection string is a **key**: with it anyone can ask your Claude questions and, if Home Assistant is connected,
  control your home. If it leaks, delete `server/.token`, run `./install.sh` and paste the new string into the app.
- **Do not open port 8787 to the internet** on your router. `--lan` is for a trusted home network only: it has no
  encryption.
- Claude on the server can search the web and write only to its memory file, `server/workdir/profile.md`.
- Photos are not saved unless you set `GLASSES_PHOTO_DIR`.
- Tell people around you: the glasses listen and take pictures.

## Uninstalling

`./install.sh --uninstall`, then delete the folder, remove the app from the phone and set the "Tap and hold" gesture back
in Meta AI.
