# WA Relay

Lets a **second WhatsApp** (Huawei App Twin, or any app in another Android user/profile) use the
**VPN that runs in the main space**, with any VPN app.

## The problem

On Android, a VPN only covers the user it was started in. Huawei's App Twin runs the twin
WhatsApp as a separate Android user, so it bypasses the main space's VPN and uses the mobile
network directly. Where the network blocks WhatsApp media, the twin can chat but can't send or
receive photos, videos or voice messages. Most VPN apps can't be installed in the twin space,
because Huawei only allows a fixed list of apps there.

## How it works

`127.0.0.1` (loopback) is shared by all Android users on the phone. WA Relay runs in the main
space and listens on loopback, and WhatsApp's built-in proxy setting in the twin points at it:

```
twin WhatsApp ──► 127.0.0.1:5222 ──► WA Relay ──► g.whatsapp.net:5222   (chat)
              ──► 127.0.0.1:7777 ──►          ──► whatsapp.net:443      (media)
                                      │
                         its own connections go through
                         whatever VPN is on in the main space
```

The relay forwards the same way WhatsApp's official proxy does. Chat connections get a PROXY
protocol v1 header, and media is plain TCP passthrough of WhatsApp's own TLS. It never sees
message contents, because WhatsApp traffic is end-to-end encrypted.

It works with **any VPN app** (v2rayNG, WireGuard, OpenVPN, sing-box, Clash, Amnezia, Psiphon, …),
because Android routes WA Relay's traffic through whichever VPN is on.

## The app

- **Status:** relay running or stopped; VPN on, off, or "on, but skips WA Relay"; twin WhatsApp
  connected; live traffic since start.
- **Start / Stop**, plus a Stop button in its notification.
- **Start when the phone starts** (on by default). If the relay program exits for any reason,
  it is started again after 3 seconds.
- **One-time setup shortcuts:**
  1. Opens WhatsApp's proxy screen with the settings filled in (choose the twin WhatsApp).
  2. Huawei's App launch settings, so the app isn't closed in the background.
  3. Battery optimization exemption.
  4. Android VPN settings, to turn on **Always-on VPN** for your VPN app so it also comes back
     after a restart.
- **Activity log** with a Copy button.

Proxy settings to enter by hand in the twin WhatsApp (Settings → Storage and data → Proxy):

| Field      | Value       |
|------------|-------------|
| Proxy host | `127.0.0.1` |
| Chat port  | `5222`, Use TLS off |
| Media port | `7777`      |

## Install

Build it (below) and install `dist/wa-relay.apk` on the phone. Then open WA Relay once and go
through the one-time setup. Its main-space notification shows it's running.

After you update the app, open it once. Huawei can block the automatic restart after an update.
A phone restart doesn't have this problem.

## Build

Needs Go, a JDK (javac), `zip`, and an Android SDK with build-tools (default `35.0.0`) and a
platform (default `android-36`). No Gradle.

```bash
export ANDROID_HOME=$HOME/Android/Sdk
app/build.sh my-key.jks my-alias my-password.txt
```

To create a signing key once (keep it, because updates must be signed with the same key):

```bash
keytool -genkeypair -keystore my-key.jks -alias my-alias -keyalg RSA -keysize 2048 -validity 10000
```

## Layout

```
relay/   the relay program (Go, built for arm64 as lib/arm64-v8a/libwarelay.so)
app/     the Android app (Java, programmatic UI) and build.sh
```

## Limits

- arm64 phones only (the relay is built for arm64-v8a).
- Some WhatsApp connections (for example link previews or the sticker store) may not use the
  proxy setting and still go direct.
- The relay listens only on `127.0.0.1`, so nothing outside the phone can use it.
