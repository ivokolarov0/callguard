# CallGuard

A personal Android call blocker. Keep your own lists of numbers to always allow or always block,
from any country, and optionally block every call from outside your own country.
No INTERNET permission, no ads, no analytics, no cloud.

## Screenshots

<table>
  <tr>
    <td><img src="docs/screenshots/home.png" width="200" alt="Home tab: protection is on, and your lists"></td>
    <td><img src="docs/screenshots/recent.png" width="200" alt="Recent calls tab: blocked calls, calls that rang with a Block button, and the statistics"></td>
    <td><img src="docs/screenshots/settings.png" width="200" alt="Settings tab: your country and the settings"></td>
  </tr>
  <tr>
    <td align="center">Home</td>
    <td align="center">Recent calls</td>
    <td align="center">Settings</td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/lists.png" width="200" alt="Your lists: allowed and blocked numbers and prefixes"></td>
    <td><img src="docs/screenshots/country.png" width="200" alt="Picking your country from the built-in list"></td>
    <td><img src="docs/screenshots/dark-theme.png" width="200" alt="The Home tab with the dark theme"></td>
  </tr>
  <tr>
    <td align="center">Allowed and blocked lists</td>
    <td align="center">Pick your country</td>
    <td align="center">Dark theme</td>
  </tr>
</table>

## Why

I started getting 2–3 robocalls every day and had no way to stop them. The blocking apps I found
were all either paid, full of ads, or selling their users' data. So I decided to vibe-code my own.
I know it will never sell anything, and it's free, as long as I have the AI credits to keep
building it.

## How it decides

First pick your country under Settings › Your country. A new install takes it from your SIM card;
an update from version 1.4 or earlier keeps Bulgaria, which is how those versions worked. The
examples below use Bulgaria (+359).

The rules are checked top to bottom, and the first one that matches wins.

| Number | Decision |
| --- | --- |
| Any number, while protection is paused | Allow (see [Pause](#pause-quick-settings-tile-and-widget)) |
| Hidden, private or unknown number | Depends on a setting (allowed by default; turn it off to block them) |
| On your allowed list | Allow, from any country |
| On your blocked list | Reject, from any country, your own country and contacts included |
| Not on your allowed list (or not in your contacts), while a [schedule](#schedules) is on | Reject. Short numbers (112, 1xx) are not affected |
| Not in your contacts, when "Allow only contacts" is on | Reject, from any country. Short numbers (112, 1xx) are not affected |
| Your country's code (`+359…`, `00359…`) | Allow |
| National format (`0888…`) and short numbers (112, 1xx) | Allow |
| Any other country code (`+44…`, `0049…`) | Reject, unless it's in your contacts and that option is on. Allowed when "Block foreign numbers" is off |

Turning off "Block foreign numbers" only turns off the country rule. Your lists and the hidden-number
setting keep working, so you can use CallGuard with your own lists only.

"Allow only contacts" is off by default and doesn't depend on "Block foreign numbers". A contact
still goes through the rules below it, so a foreign contact rings only if "Allow foreign contacts"
is on too (or "Block foreign numbers" is off). Short numbers are numbers of up to 6 digits without
a country code; in countries where ordinary numbers are that short too (the Falklands, Andorra,
Greenland and a few others), only numbers of up to 3 digits count. A caller can fake a short
number, and such a call still rings. If CallGuard can't read your contacts, or the lookup fails,
this rule is skipped so calls still ring, and the Settings tab shows a warning when access is
missing. Contacts in a work profile count as contacts.

### Countries

CallGuard has a built-in table of about 240 countries and territories with their calling codes, so it knows that
`+44` is the UK and `+1 876` is Jamaica. It also knows each country's national prefix (`0` in most
of Europe, `8` in Russia, `1` in the US, none in Italy or Spain), so `020 7946 0000` and
`+44 20 7946 0000` count as the same number when your country is the UK.

When countries share a code, the longer code wins: for the US, `+1 876…` (Jamaica) is foreign,
and for Russia, `+7 7…` (Kazakhstan) is foreign. The US and Canada share `+1` with no separate
code, so they count as one country.

### Allowed and blocked lists

You add entries yourself in the app, under Home › Your lists. An entry is either one number or a prefix ending in `*`:

- `0888123456` matches that number in every format (`0888…`, `+359888…`, `00359888…`).
- `+44*` matches every UK number, and `0700*` matches every `+359700…` number.

"Add a whole country" lets you pick a country from the list and add its code as a prefix
(`+43*` for Austria) to either list. Each entry shows the country it belongs to.

An entry can also be temporary. Before adding it, set "Keep in the list" to 1 hour, 1 day, 1 week,
30 days or a date of your choice (the entry then lasts until the end of that day). For example, allow a
delivery driver's number for an hour, or block a number for 30 days. The list shows how much time an
entry has left. When the time is up, the entry stops matching straight away and disappears from the list.
Adding the same entry again replaces its end time, so you can make a temporary entry permanent.

You can give an entry a short note, such as "dentist" or "energy company robocall", when you add it,
or later by tapping it. The note is shown under the number, next to the blocked calls that the entry
blocked (on the Recent calls tab), and in the result of "Check a number". Once the lists get long, a search box above
them finds entries by number or by note.

If a number matches both lists, the more specific entry wins: an exact number beats a prefix, and a
longer prefix beats a shorter one. On a tie, the allowed list wins.

Blocked calls don't ring and are added to a list in the app (the last 200). By default CallGuard
doesn't show a notification for them either. Rejected calls leave no trace on screen; a silenced
call is shown while it lasts, and your phone then shows its own missed-call notification.

### Export and import

Android's own backup doesn't keep CallGuard's lists, so uninstalling the app or moving to a new phone
loses them. To keep them, go to Home, tap "Export lists" at the bottom of "Your lists" and pick
where the file goes (Downloads, Google Drive, a USB stick). On the other phone, tap "Import lists" and
pick that file. Notes and the end of temporary entries go with the numbers. CallGuard tells you how
many numbers it found and asks whether to add them to your lists or replace your lists with them. If
a number is already on the other list, the file wins. Replacing removes
every number that isn't in the file, so CallGuard asks once more first. Your lists can hold up to
1,000 numbers. This uses the system file picker, so it needs no permission and nothing is sent
anywhere. Settings aren't included.

The file is plain text, one entry per line, so you can also write or edit one by hand:

```
callguard-lists 1
allow +359888123456 note=Mum
block +44* until=2027-01-01T10:00:00Z
```

- `until=` is when a temporary entry ends, in UTC. An entry that has already ended isn't imported.
- `note=` is the note, and always comes last: everything after it up to the end of the line is the note.
- Numbers in national format (`allow 0888 123 456`) get the code of the country chosen on the phone
  that imports them; exported files always use the international format.
- Empty lines are ignored, and so is everything after a `#` (before `note=`), so you can add comments.

Any other line that isn't `allow` or `block` followed by a number or prefix is skipped, and
CallGuard says how many lines it skipped.

### Reject or silence

"Reject" in the table above means the call is blocked. Under Settings › When a call is blocked you
choose what that does:

- **Reject** (default): CallGuard hangs up the call straight away. The caller usually hears a busy
  tone or goes to voicemail, depending on the carrier. The call still shows up in your phone's call
  log, marked as blocked.
- **Silence**: the call isn't hung up. Your phone shows it but doesn't ring or vibrate, the caller
  hears it ringing until they give up, and it ends up in your phone's call log as a missed call.
  You can still answer it while it's on screen. To the caller it looks as if you didn't pick up.

Either way the call is added to CallGuard's blocked calls list and counted in the statistics as
soon as it comes in. A silenced call stays there even if you answer it, because CallGuard can't
see what happens to a call after it decides.

### Schedules

Under Settings › Schedules you can apply stricter rules at set times, for example "at night, only my allowed
list and contacts can ring". A schedule has a start time, an end time, the days of the week, and
what happens while it's on:

- **Only your allowed list and contacts ring** (the default). Contacts still go through the rules
  below, so a foreign contact rings only if "Allow foreign contacts" is on too. If CallGuard can't
  read your contacts, this schedule doesn't block anyone, not even hidden numbers, and the
  Settings tab shows a warning.
- **Only your allowed list rings.**
- **Every call is silenced.** Every call that would ring is silenced instead, numbers on your
  allowed list too, even if "When a call is blocked" is set to Reject. Calls that are blocked anyway
  are rejected or silenced as usual.

A schedule only adds restrictions: outside it, and for calls it lets through, the normal rules
apply. Your blocked list keeps working, and short numbers like 112 always ring. A pause overrides
schedules.

A schedule may cross midnight, such as 22:00–07:00. Its days are the days it starts on, so a Friday
22:00–07:00 schedule lasts until Saturday 07:00. The same start and end time means the whole day.
Times follow the phone's clock and time zone and are checked when a call comes in, so changing the
time, the time zone or daylight saving time doesn't need anything to be rescheduled. On the day
the clocks go forward, the skipped hour doesn't exist; when they go back, the repeated hour counts
twice.

While a schedule is on, the status card on the Home tab says so and until when. That's when stricter rules really
stop: an all-day schedule runs until midnight (or later, if the next day is selected too), and
schedules that follow each other count as one.

Calls a schedule blocks show up in the blocked calls list as "Blocked by a schedule" and count like
any other blocked call. Calls it silences show up there as "Silenced by a schedule", so you can see
who called, but they often come from your contacts or your allowed list, so they don't count as
blocked: they're left out of the statistics, the counters, the widget and the daily summary, and
they don't get a notification.

### Pause, Quick Settings tile and widget

Tap Pause on the Home tab to let every call ring for 1 hour, or until you turn protection back
on. While it's paused, nothing is blocked, not even numbers on your blocked list or hidden numbers.
CallGuard stays your caller ID & spam app, so your settings and lists are all still there when the
pause ends. Calls that ring during a pause show up in the Recent calls tab, so you can still block a
number from there.

You don't have to open the app for this:

- **Quick Settings tile**: edit your Quick Settings and add the CallGuard tile. It shows whether
  protection is on, and a tap pauses it for 1 hour or turns it back on. On a locked phone you have to
  unlock first. Long-press the tile to open the app on the Home tab.
- **Home screen widget**: add the CallGuard widget from your launcher's widget list. It shows whether
  protection is on and how many calls were blocked today, with a button to pause it for 1 hour or
  turn it back on. Tap the rest of the widget to open the app on the Home tab.

The tile, the widget and the app always show the same state. A 1-hour pause ends by itself.

### Notifications

Under Settings › Notify me about blocked calls you can choose:

- **Off** (default): no notifications from CallGuard.
- **Every call**: a silent notification with the number and the reason, and an "Allow this number"
  button that adds it to your allowed list. With Silence it says "Silenced" instead of "Blocked",
  because the call is still on screen and you can answer it.
- **Daily summary**: one silent notification a day at a time you pick (20:00 by default), such as
  "3 calls blocked · Since 11 Dec, 20:00". Tap it to open the blocked calls list. If nothing was
  blocked since the last summary, there's no notification. The time is approximate: to save battery,
  Android may deliver it up to 15 minutes late, or later if the phone has been idle for a long time.
  If the phone was off at that time, the summary comes as soon as the phone is on again.

### Who's calling

Turn on "Show the caller's country" to get a notification such as "Incoming call from 🇦🇹 Austria"
while a foreign number rings. The notification also says whether the number is on your allowed
list. The country comes from the built-in table, and nothing is looked up online. Contacts and
numbers from your own country don't get one, because the phone already shows enough for those.
Telling contacts apart needs access to your contacts, which the app asks for when you turn the
setting on. Without it, contacts get the notification too.

The notification is silent. It clears itself after 45 seconds, or when the next call comes in,
because CallGuard can't see when a call ends. It's off by default.

## Requirements

- Android 10+ (minSdk 29)
- Kotlin, Gradle Kotlin DSL, no third-party libraries (only JUnit for tests)
- Permissions. The two that need your approval are optional, and the app asks for each only when
  you turn on a setting that needs it:
  - `READ_CONTACTS` for "Allow only contacts", "Allow foreign contacts", "Show the caller's country"
    and schedules that let contacts ring.
  - `POST_NOTIFICATIONS` (Android 13+) for "Show the caller's country" and "Notify me about
    blocked calls".
  - `RECEIVE_BOOT_COMPLETED` (granted at install) schedules the daily summary again after the
    phone restarts.

## Build

```
./gradlew testDebugUnitTest assembleDebug
```

The APK ends up in `app/build/outputs/apk/debug/app-debug.apk`. A prebuilt APK is available under
[Releases](https://github.com/ivokolarov0/callguard/releases).

## Releases

Bump `versionCode` and `versionName` in `app/build.gradle.kts`, push, and publish a GitHub release
tagged `v` + `versionName` (for example `v1.6`). The "Android app" workflow then runs the tests,
builds the APK and attaches it to the release as `CallGuard.apk`, with its SHA-256 in the notes.
It stops if the tag doesn't match `versionName`.

Android only installs an update when it's signed with the same key as the installed app. Releases
are signed with the owner's debug key, which the workflow reads from the repository secret
`ANDROID_DEBUG_KEYSTORE_BASE64`. Set it once, from the computer that built the earlier releases:

```
[Convert]::ToBase64String([IO.File]::ReadAllBytes("$HOME\.android\debug.keystore")) | gh secret set ANDROID_DEBUG_KEYSTORE_BASE64 -R ivokolarov0/callguard
```

The workflow checks the certificate and fails if the APK is signed with any other key. Run by hand
from the Actions tab, it builds a branch and keeps the APK as a workflow artifact; give it a tag to
attach the APK to that release instead.

## Install

The app is in English by default. Switch to Bulgarian with the language button in the top-right
corner. It follows your phone's light or dark theme.

1. Copy the APK to your phone and open it (allow "Install unknown apps"),
   or over USB: `adb install -r app-debug.apk`.
2. Open CallGuard, go to the Settings tab and check that "Your country" is right, and change it if
   it isn't.
3. On the Home tab, tap "Turn on protection" and pick CallGuard as the "Caller ID & spam app".
4. Optional: turn on "Allow foreign contacts" and allow access to your contacts, so foreign numbers
   saved in your contacts still ring. Turn it off again to stop using your contacts.

The app has three tabs at the bottom:

- **Home**: whether protection is on, the Pause button, and your allowed and blocked lists. Tap
  the blocked calls count on the status card to open the blocked calls list.
- **Recent calls**: the blocked calls, then the calls that rang (so you can block a number that
  got through), then the statistics, with a line between each section.
- **Settings**: your country and the other settings, your schedules, and "Check a number".

Tap a number in the blocked calls list to add it to your allowed list.

The calls that rang are the latest 50, so a number that got through can be
blocked in one tap with its Block button. Tap the number itself to choose whether to always block
it or always allow it. Only calls let through by your country setting or as a contact show up there: numbers on
your lists, hidden numbers and short numbers like 112 don't. CallGuard keeps this list itself
rather than reading your phone's call log, so it needs no extra permission, but it only has calls
that came in while CallGuard was your caller ID & spam app. Like the blocked calls list, it stays on
your phone, and its Clear button deletes it.

The Statistics section on the Recent calls tab shows how many calls were blocked each day over the last 7 or 30 days, and
the totals by reason, country and number. It's kept apart from the blocked calls list, which holds
only the latest 200 calls, so clearing the list doesn't reset it. Reset it with its own button.

## Limitations

- Doesn't cover WhatsApp, Viber or other VoIP calls.
- Spoofed numbers from your own country get through the filter.
- The country table is built in and may miss a recent change to a country's numbering plan.
  If a national prefix is wrong, list entries may not match both formats of a number;
  `+…` entries always work.
- Doesn't record calls.
