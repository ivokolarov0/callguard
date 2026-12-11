# CallGuard

A personal Android call blocker. Keep your own lists of numbers to always allow or always block,
from any country, and optionally block every call from outside Bulgaria.
No INTERNET permission, no ads, no analytics, no cloud.

## Why

I started getting 2–3 robocalls every day and had no way to stop them. The blocking apps I found
were all either paid, full of ads, or selling their users' data. So I decided to vibe-code my own.
I know it will never sell anything, and it's free, as long as I have the AI credits to keep
building it.

## How it decides

The rules are checked top to bottom, and the first one that matches wins.

| Number | Decision |
| --- | --- |
| Hidden, private or unknown number | Depends on a setting (allowed by default; turn it off to block them) |
| On your allowed list | Allow, from any country |
| On your blocked list | Reject, from any country, Bulgarian numbers and contacts included |
| `+359…`, `00359…` | Allow |
| National format (`0888…`) and short numbers (112, 1xx) | Allow |
| `+XX…` or `00XX…` (not 359) | Reject, unless it's in your contacts and that option is on. Allowed when "Block foreign numbers" is off |

Turning off "Block foreign numbers" only turns off the country rule. Your lists and the hidden-number
setting keep working, so you can use CallGuard with your own lists only.

### Allowed and blocked lists

You add entries yourself in the app, under "Your lists". An entry is either one number or a prefix ending in `*`:

- `0888123456` matches that number in every format (`0888…`, `+359888…`, `00359888…`).
- `+44*` matches every UK number, and `0700*` matches every `+359700…` number.

If a number matches both lists, the more specific entry wins: an exact number beats a prefix, and a
longer prefix beats a shorter one. On a tie, the allowed list wins.

Rejected calls don't ring, don't show a notification, and are added to a list in the app
(the last 200).

## Requirements

- Android 10+ (minSdk 29)
- Kotlin, Gradle Kotlin DSL, no third-party libraries (only JUnit for tests)
- The only permission is `READ_CONTACTS`, used for the contacts exception

## Build

```
./gradlew testDebugUnitTest assembleDebug
```

The APK ends up in `app/build/outputs/apk/debug/app-debug.apk`. A prebuilt APK is available under
[Releases](https://github.com/ivokolarov0/callguard/releases).

## Install

The app is in English by default. Switch to Bulgarian with the language button in the top-right
corner. It follows your phone's light or dark theme.

1. Copy the APK to your phone and open it (allow "Install unknown apps"),
   or over USB: `adb install -r app-debug.apk`.
2. Open CallGuard and allow access to your contacts.
3. Tap "Turn on protection" and pick CallGuard as the "Caller ID & spam app".

Tap a number in the blocked calls list to add it to your allowed list.

## Limitations

- Doesn't cover WhatsApp, Viber or other VoIP calls.
- Spoofed Bulgarian numbers get through the filter.
- Call recording isn't built in. A button in the app opens your phone app's call settings, where
  recording may be available.
