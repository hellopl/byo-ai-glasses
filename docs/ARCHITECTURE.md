# Architecture and what can be swapped

*[По-русски](ru/ARCHITECTURE.md)*

✅ tested · 🟡 ready but not tested · 🔧 needs to be written

## 1. How it is built

```mermaid
flowchart TB
  G["👓 Glasses<br/>mic, sound, camera"]
  P["📱 Android app<br/>speech → text, voice"]
  N["🔒 Tailscale"]
  S["🖥️ Server<br/>POST /ask, POST /tts"]
  C["🧠 Claude Code<br/>on your subscription"]
  V["🔊 Silero voice"]
  H["🏠 Home Assistant"]
  G <-->|Bluetooth| P
  P <-->|"question, photo, answer"| N
  N <--> S
  S <--> C
  S -.-> V
  C -.-> H
  classDef must stroke-width:3px
  class G,P,N,S,C must
```

Thick border: the main chain. Dotted line: optional.

## 2. What can replace what

```mermaid
flowchart TB
  subgraph A["Launch"]
    A1["✅ long press"] --- A2["✅ button in the app"] --- A3["🟡 Siri on iPhone"]
  end
  subgraph B["Phone"]
    B1["✅ Android"] --- B2["🟡 iPhone + Siri, no camera"] --- B3["🔧 iOS app"]
  end
  subgraph D["Connection"]
    D1["✅ Tailscale"] --- D2["🟡 home Wi-Fi"]
  end
  subgraph E["Server"]
    E1["✅ Home Assistant add-on"] --- E2["🟡 Linux, cloud"] --- E3["🟡 macOS, Windows + WSL2"]
  end
  subgraph F["Brain"]
    F1["✅ Claude Sonnet / Opus"] --- F2["🟡 Gemini or ChatGPT<br/>from the app, no server"]
  end
  A --> B --> D --> E --> F
```

| Block | Now | Can be replaced with | What you lose |
|---|---|---|---|
| Launch | long press ✅ | button in the app ✅ | you have to take the phone out |
| Phone | Android ✅ | iPhone + Siri 🟡, iOS app 🔧 | with Siri: the camera and launching from the temple |
| Connection | Tailscale ✅ | home Wi-Fi 🟡 (`--lan`) | use away from home, encryption |
| Server | Home Assistant add-on ✅ | Linux, cloud, macOS, WSL2 🟡 | nothing |
| Brain | Claude Sonnet / Opus ✅ | Gemini Live, ChatGPT 🟡 | memory, smart home, your Claude |
| Voice | Silero ✅ (Russian only) | Grok TTS (paid xAI key) 🟡, Gemini through Home Assistant ✅, phone voice 🟡 | voice quality |
| Smart home | Home Assistant ✅ | remove it ✅ | home control |

## 3. When something fails

```mermaid
flowchart TB
  Q["🎙️ Question"] --> M{"Glasses connected?"}
  M -->|yes| M1["glasses microphone"]
  M -->|no| M2["phone microphone,<br/>spoken warning"]
  M1 --> S{"Server and Claude<br/>respond?"}
  M2 --> S
  S -->|no| X["❌ spoken error<br/>no fallback"]
  S -->|yes| K{"Photo needed?"}
  K -->|no| V{"Natural voice<br/>in time?"}
  K -->|"yes, worked"| V
  K -->|"yes, failed"| K2["answer without it<br/>and the reason"]
  K2 --> V
  V -->|yes| O1["🔊 Silero (or Grok, Gemini)"]
  V -->|no| O2["🔊 phone voice"]
```

Switching is automatic. If Grok is late or fails, Silero says the phrase (Russian only), then the phone. The fallbacks new in version 0.1.31 have not been tested on the glasses yet.

## 4. What must not break

This is all the app and the server know about each other. While the contract holds, either side can be rewritten.

| Request | Sends | Gets back |
|---|---|---|
| `POST /ask` (required) | `{text, image?, media_type?, lang?, stream?, cut?}` | `{answer, need_camera}` |
| `POST /tts` (optional) | `{text, voice, lang, stream}` | audio; with `stream` raw PCM as it is made; on any error the phone speaks |
| `GET /check` (connection check) | — | `{ok, model, …}` |

Every request carries the header `Authorization: Bearer <token>`.

- `lang` is the language of the conversation, e.g. `pl-PL`; Claude answers in it.
- `need_camera: true` means "send a photo and ask again".
- An empty `answer` means "that was not for me, stay silent".
- `stream: true` asks for the answer as it is written: one JSON per line, `{"text": "a sentence"}` for each sentence and
  the usual `{answer, need_camera}` (or `{error}`) last. **Closing the connection midway interrupts Claude.**
- `cut: true` means "the user interrupted your previous answer".

## 5. The weak point

The app will not start a conversation until the glasses are linked through Meta and camera access is granted, **even if
you only need voice**. If Meta's developer mode goes away, everything stops, although the sound itself travels over
ordinary Bluetooth.

🔧 A "voice only" mode would remove this dependency: questions and answers without the camera and without Meta's identity
verification.
