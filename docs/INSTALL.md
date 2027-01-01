# Installing Lyfra

Lyfra isn't on the Play Store and won't be: Google doesn't allow apps that read SMS for this kind of use. You install the APK yourself. It takes about five minutes the first time. Android 10 or newer.

A printable, shareable version of these steps: [Lyfra-Install.pdf](Lyfra-Install.pdf).

## 1. Download the APK

Get `lyfra-<version>.apk` from the [releases page](../../../releases) or Lyfra's website: the only official sources.

To check the file (optional, on a computer):

```bash
sha256sum -c SHA256SUMS.txt
apksigner verify --print-certs lyfra-<version>.apk
```

The certificate fingerprint must match the one in the release notes.

## 2. If Play Protect blocks it, turn it off just for this install

Lyfra asks for SMS and notification access, so Google Play Protect may block it. In some countries, India included, it shows **"App blocked to protect your device"** with no option to install anyway. This happens to any sideloaded app that asks for these permissions.

**Why it is flagged:** Play Protect flags Lyfra for two reasons: it reads SMS and notifications, and it isn't on the Play Store, so Google has not reviewed it. Any app installed from a file that asks for these permissions gets the same warning. Lyfra's code is public, and every release lists the APK's checksum and signing fingerprint so you can check the file is the real one.

First try the safe way: if the warning has **More details → Install anyway**, use that and leave Play Protect on. Only if there is no such button:

1. Play Store → your profile picture → **Play Protect**.
2. The ⚙ settings icon (top right) → turn off **Scan apps with Play Protect** → confirm.
3. Install Lyfra (step 3).
4. **Turn Play Protect back on straight away** with the same switch. Lyfra keeps working, and its updates aren't affected.

> Play Protect scans apps for malware. Turning it off is your choice; skip this step if Android lets you install without it. Only do it for an APK from Lyfra's official releases page, only for the minute it takes to install, and never leave it off.

Technical users can skip this with `adb install lyfra-<version>.apk` instead.

## 3. Install

Open the downloaded file. Android asks to **allow installing unknown apps** from your browser or file manager: **Settings** → turn on **Allow from this source** → back → **Install**. You can turn that back off afterwards; Lyfra updates itself.

## 4. Allow restricted settings (Android 13 and newer)

Android blocks sideloaded apps from getting notification access until you allow it. If the permission is greyed out or says "restricted":

1. **Settings → Apps → Lyfra**.
2. **⋮** (top right) → **Allow restricted settings** → confirm with your PIN or fingerprint.
3. Back in Lyfra, grant the permission again.

## 5. Open Lyfra and follow the walkthrough

Each permission screen says why it's needed and what is kept; all are optional.

On Samsung, Xiaomi, OnePlus, Vivo and Oppo phones, set Lyfra's battery use to **Unrestricted** (Settings → Apps → Lyfra → Battery) so it keeps running in the background.

## Connect your assistant

Lyfra works on its own. To let Claude, ChatGPT or another MCP assistant read your day you need a **relay address**: your own relay (a free Cloudflare Worker, about ten minutes once: see the relay section of the README) or one someone shares with you. The relay only passes messages along and stores nothing about you.

**No relay yet?** From version 0.6.6 there is a free 2-week trial: tap **Try free for 2 weeks** on the same screen instead of steps 2 and 3 below. Lyfra connects to a trial relay run by its developer and fills in the address and token for you; continue from step 7. The trial relay stores none of your data, but your AI's questions and your phone's answers pass through it in readable form, so you are trusting its operator for those two weeks. It stops 14 days after your first connection. To move to your own relay later: type its address, tap **Generate token**, tap **Save & sync**, and add the new connector link to your AI.

### 6. In Lyfra: relay address, token, save

1. Open Lyfra → Settings → Your AI → **AI connection** (the setup walkthrough has the same step, **Your relay**).
2. Type the relay address (`https://…`).
3. Tap **Generate token**. (If you set a `DEVICE_TOKEN` on your relay yourself, paste that one instead.)
4. Tap **Save & sync** (walkthrough: **Save & connect**) and wait for **● Connected**.

Generate the token once: a new token disconnects your AI until you add the new key to it.

### 7. In your AI app: add the connector

In Claude (claude.ai or the desktop app): open [claude.ai/customize/connectors](https://claude.ai/customize/connectors) (Settings → Connectors) → **+ Add** → **Add custom connector**. Custom connectors work on every Claude plan, Free included (Free allows one custom connector); see [Claude's guide](https://support.claude.com/en/articles/11175166-getting-started-with-custom-connectors-using-remote-mcp). Name it Lyfra, URL = the relay address followed by `/mcp`, sign-in = OAuth, then **Connect**. On the Lyfra sign-in page that opens, paste the key from **Copy key** in the app.

The quick way: tap **Copy link** in the app and paste that whole link as the URL with no sign-in. It contains your key, so treat it like a password.

ChatGPT and other assistants that support custom MCP connectors work the same way.

### 8. Send the first message

In a new chat with Lyfra switched on, ask: "I've just connected Lyfra. Call get_data_status and get_overview, tell me what's coming through, then ask me my goals and how strict you should be." The [install guide PDF](Lyfra-Install.pdf) has the full first message, a ready-made hourly check-in, and troubleshooting.

### If it doesn't connect

- **AI says the phone is offline:** the app must show ● Connected. If it does, your AI is signed in with an old key: disconnect Lyfra in the AI app, connect again and paste the current **Copy key**.
- **"That key isn't right":** copy the key again after ● Connected; don't generate a new token in between.
- **"Not found" when adding the connector:** with OAuth the URL is the relay address plus `/mcp` and nothing else.
- **"The relay didn't accept this token":** another phone claimed the relay first, or you set a `DEVICE_TOKEN` on it and the app has a different one. See the relay README for how to reset it.
