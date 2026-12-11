# iPhone

*[По-русски](ru/IOS.md)*

There is **no** iOS app. The current one is written for Android and cannot be ported automatically. There are two options.

## Option 1. A Siri shortcut, no app

The server already does everything needed, and to an iPhone the glasses are an ordinary Bluetooth headset.
**We have not tested this.**

First set up the [server](INSTALL.md#step-2-computer-the-server) and **Tailscale** on the iPhone. Meta's identity
verification is not needed. In the Shortcuts app create a shortcut called "Ask Claude":

1. **Dictate Text**: your language, stop listening after a pause.
2. **Get Contents of URL**: `http://100.x.y.z:8787/ask`, method **POST**, request body **JSON**:
   `text` = "Dictated Text". Header `Authorization` = `Bearer TOKEN` (the part of the connection string after `#`).
3. **Get Dictionary Value**: key `answer`.
4. **Speak Text**.

To run it: "Hey Siri, Ask Claude", the Action button or a widget.
**You will not get** the glasses' camera or launching from the temple, and every question is a new launch.

## Option 2. A real app

Meta has an [SDK for iOS](https://github.com/facebook/meta-wearables-dat-ios), so voice and camera are possible. But:

- the app has to be **written from scratch** in Swift; the server stays the same;
- it takes a **Mac with Xcode 26.4+**, an iPhone with iOS 17.2+ and a verified Meta account;
- **the App Store is closed:** Meta says publishing is
  [not supported yet](https://wearables.developer.meta.com/docs/develop/dat/build-integration-ios/). Other people can
  only get it through test channels;
- **launching from the temple will most likely not work:** our trick relies on seeing another app start playing music,
  and iOS does not let apps see that. Siri or the Action button would replace it.
