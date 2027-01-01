# Building apps for Gearslip

Gearslip renders four kinds of app on a car screen. This page specifies all four, along with
[cards](#cards) in the nav bar, [assistants](#gearslip-assistants), and commands.

| Kind | What it is | Status |
| --- | --- | --- |
| [Templated apps](#templated-apps) | An AndroidX Car App Library app. Gearslip hosts it. | Works today |
| [Media apps](#media-apps) | A `MediaBrowserService` that opted in to Android Auto. | Works today |
| [Messaging apps](#messaging-apps) | An app whose notifications opted in to Android Auto. | Works today |
| [Gearslip apps](#gearslip-apps) | A native Gearslip screen, described over binder. | Works today |

## Which one do I write?

| You want to | Write | Start from |
| --- | --- | --- |
| Draw a map, or build screens that also run on Android Auto | A [templated app](#templated-apps) | Google's [car app samples](https://github.com/android/car-samples/tree/main/car_app_library) |
| Play audio | A [media app](#media-apps) | Your player's `MediaSession` |
| Send and receive messages | A [messaging app](#messaging-apps) | Your app's notifications |
| Put a simple screen in the car, for Gearslip only | A [Gearslip app](#gearslip-apps) | Our [app template](https://github.com/twinksoftware/gearslip-app-template) |
| Show a picture or a line of text in the nav bar | A [card](#cards) | The [Gearslip SDK](https://github.com/twinksoftware/gearslip-sdk)'s sample |
| Answer what the driver says | A [Gearslip assistant](#gearslip-assistants) | The [Gearslip SDK](https://github.com/twinksoftware/gearslip-sdk)'s sample |

When in doubt, write a templated app. The Car App Library does more, and your app runs on Android
Auto as well. A Gearslip app takes less code, but it draws no map, shows no pictures, and can't
record. An app can have a screen, an assistant, or both.

Gearslip's package name is `app.seb3thehacker.gearslip`. It declares
`android.car.permission.TEMPLATE_RENDERER`.

---

## Templated apps

A templated app exports a `CarAppService`, describes each screen as a `Template`, and lets the
host draw it. Gearslip implements the host half of that protocol, so an existing Android Auto app
needs no Gearslip-specific code. Build it against the AndroidX Car App Library as you would for
any other host.

### Letting Gearslip in

Your app decides which hosts may render it, through the `HostValidator` your `CarAppService`
returns.

Gearslip declares `android.car.permission.TEMPLATE_RENDERER`. Car App Library 1.8.0-beta01
and earlier, and 1.9.0-alpha01, accept any host holding it, so Gearslip passes the default
validator. From 1.8.0-rc01 and 1.9.0-alpha02 the library checks that permission only on
Android Automotive, so on a phone Gearslip passes only when your allowlist names it. Add this
entry:

```xml
<!-- res/values/arrays.xml -->
<array name="hosts_allowlist">
    <item>4cc56ebdd13a54d260eca9b7e2b2ae6b30e2f225bfda8f508f0709edf084948b,app.seb3thehacker.gearslip</item>
</array>
```

```java
@Override
public HostValidator createHostValidator() {
    return new HostValidator.Builder(getApplicationContext())
            .addAllowedHosts(R.array.hosts_allowlist)
            .build();
}
```

That digest belongs to Gearslip's release signing certificate. A Gearslip you built yourself
carries your own debug key and a different digest, so read the fingerprint off the APK you
actually installed when an allowlist entry fails to match.

Write each entry as the digest first, then a comma, then the package name. The digest is the
SHA-256 of the host's signing certificate as 64 lowercase hex characters, with no colons and no
`0x` prefix. The builder lowercases the entry and strips spaces, but it keeps colons, so convert
`keytool` output before pasting it:

```
keytool -list -v -keystore <keystore> -alias <alias> \
  | grep 'SHA256:' | cut -d' ' -f3 | tr -d ':' | tr 'A-Z' 'a-z'
```

Reading the installed APK is more reliable, because it fingerprints the key that actually signed
the build, and `apksigner` already prints the required format:

```
apksigner verify --print-certs Gearslip.apk | grep 'SHA-256 digest'
```

During development, `HostValidator.ALLOW_ALL_HOSTS_VALIDATOR` accepts every host. Ship a real
validator instead.

An app that refuses a host returns no binder at all. Gearslip reports that as
`the app refused to bind - host not accepted`. Your own side logs the reason under the tag
`CarApp.Val`, including the exact `addAllowedHost` call to add, so read logcat there first.

### Discovery

Gearslip finds templated apps by querying `androidx.car.app.CarAppService`, then re-querying with
each known category to recover which ones your intent filter matched. Declare the categories you
belong to, or Gearslip files you under `app`:

```xml
<service android:name=".MyCarAppService" android:exported="true">
    <intent-filter>
        <action android:name="androidx.car.app.CarAppService" />
        <category android:name="androidx.car.app.category.NAVIGATION" />
    </intent-filter>
</service>
```

Gearslip recognises the `NAVIGATION`, `POI`, `PARKING`, `CHARGING`, `MESSAGING`, `CALLING`,
`SETTINGS`, `IOT` and `WEATHER` categories. Navigation apps start automatically on the home
screen when the driver used them last.

### The handshake

Gearslip offers car API level 8. It negotiates down to
`min(8, yourLatestCarAppApiLevel)` and refuses the app when that falls below your
`minCarAppApiLevel`, rather than drawing it wrongly. Keep your minimum at 8 or below.

### Templates Gearslip renders

Gearslip renders all sixteen templates. Ten describe their own content:

`ListTemplate`, `GridTemplate`, `PaneTemplate`, `MessageTemplate`, `LongMessageTemplate`,
`SearchTemplate`, `SignInTemplate`, `TabTemplate`, `SectionedItemTemplate`,
`MediaPlaybackTemplate`.

Six draw a map underneath and take chrome over the top:

`NavigationTemplate`, `MapWithContentTemplate`, `MapTemplate`, `PlaceListNavigationTemplate`,
`RoutePreviewNavigationTemplate`, `PlaceListMapTemplate`.

`SearchTemplate` and `SignInTemplate` need text. A phone keyboard cannot appear on the car's
virtual display, so Gearslip draws its own and feeds the result back through the template's
listener.

A `PlaceListMapTemplate` or `PlaceListNavigationTemplate` with an
`OnContentRefreshListener` gets a refresh button in its header.

### Starting other things

`CarContext.startCarApp` works while your app is on the car screen:

| Intent | What Gearslip does |
| --- | --- |
| `CarContext.ACTION_NAVIGATE` with a `geo:` link | Opens your app if it's a map, otherwise the driver's map app, and passes it the link |
| `Intent.ACTION_DIAL` or `Intent.ACTION_CALL` with a `tel:` link | Shows the number and calls it if the driver agrees |

Gearslip ignores other intents, and numbers that contain `*` or `#`.

### Content limits

Gearslip reports these limits through the constraint service, and expects you to honour them:

| Limit | Value |
| --- | --- |
| Grid items | 12 |
| Pane rows | 4 |
| Route list rows | 3 |
| Anything else | 12 |

Gearslip enables app-driven refresh, so you may invalidate your own template without the driver
touching the screen.

### Drawing a map

A navigation app draws its own pixels. Gearslip lends it a real `Surface` taken from a
`SurfaceView` inside the car's virtual display, so your map reaches the head unit through the
existing video pipe. Gearslip never reads those pixels back.

Gearslip then reports which part of that surface the driver can see. Treat the visible area as
the region safe for your own controls, and the stable area as the region that never gets
covered. Gearslip reports the same area for both, and it depends on the template:

| Template | What Gearslip covers |
| --- | --- |
| `NavigationTemplate` | A strip along the bottom for the trip estimate |
| `MapWithContentTemplate`, `MapTemplate`, and the place list and route preview templates | A content pane on the left |

The turn card and map buttons float over the visible area, as they do in Android Auto.

Your app receives four gestures, never raw touches: `onClick`, `onScroll`, `onFling` and
`onScale`. Coordinates are surface pixels. Scroll distances follow `GestureDetector`'s
convention, which reports the previous position minus the current one.

### Car hardware

Gearslip passes on what the car sends through `CarInfo` and `CarSensors`:

| Request | What you get |
| --- | --- |
| Model | The name and year the car gives. It names no maker. |
| Speed | The car's speed |
| Mileage | The odometer |
| Energy level | Fuel percentage, range, and the low-fuel warning |
| Compass | The heading only |
| Car location | The car's own GPS, if your app holds `ACCESS_FINE_LOCATION` |

You can ask once or subscribe. Cars differ in what they send, and many send little. Gearslip
answers "unsupported" to a request for anything else, and to a single request for a reading the
car hasn't sent. A subscription to such a reading stays silent until the car sends one, so never
make a screen wait for it.

Gearslip accepts the suggestions an app pushes and discards them, because no screen shows them
yet. Your app will not fail for offering them.

### The car's microphone

A templated app can record the driver with `CarAudioRecord`, from car API level 5. The audio is
16 kHz, mono, 16-bit, from the car's microphone, or from the phone's when the car has none.

`CarAudioRecord` needs the projected library beside the main one:

```kotlin
implementation("androidx.car.app:app:<version>")
implementation("androidx.car.app:app-projected:<version>")
```

```java
CarAudioRecord record = CarAudioRecord.create(carContext);
record.startRecording();
byte[] audio = new byte[CarAudioRecord.AUDIO_CONTENT_BUFFER_SIZE];
int length;
while ((length = record.read(audio, 0, audio.length)) >= 0) {
    // Use the first length bytes. Call stopRecording() when you have what you need.
}
record.stopRecording();
```

Run the loop off the main thread, and take audio focus first, as the library's documentation
asks. Gearslip pauses the music too.

Gearslip lends the microphone only when:

- your app holds `RECORD_AUDIO`, so ask the driver for it first;
- your app is on the car screen; and
- no phone call is active.

One app listens at a time, and Gearslip's own voice comes first. When Gearslip refuses the
microphone or takes it back, `read` returns `-1`. Don't keep or log audio the driver didn't ask
you to.

The showcase and navigation apps in Google's
[car app samples](https://github.com/android/car-samples/tree/main/car_app_library) both record.

### While the car moves

Gearslip locks some of what your app shows until the car stops:

- the car keyboard, so the driver can't type a search on the car screen;
- the body of a `LongMessageTemplate` or a `SignInTemplate`, though its actions still work; and
- any action you wrap in `ParkedOnlyOnClickListener`.

Design each screen to work without them.

### Day and night

Gearslip decides whether it is dark outside and pushes that to your app as a configuration
change, with `UI_MODE_NIGHT_YES` or `UI_MODE_NIGHT_NO`. Take your map style from the
configuration the host reports. The configuration also carries the car's density, screen size and
orientation, and always sets `UI_MODE_TYPE_CAR`.

### Spoken directions

Android lets no ordinary app record another app's navigation audio, so on its own Gearslip can't
pass your voice prompts to the car. Unless Shizuku records them, Gearslip speaks the turns itself
from your trip, with the phone's text-to-speech. To have your own voice play on the car's
directions channel instead, hand it to Gearslip.

The interface, `IMapVoice`, is in the [Gearslip SDK](https://github.com/twinksoftware/gearslip-sdk#speak-your-own-directions)
from version 1.2.0. The SDK needs Android 9. If your app runs on older versions, copy
[IMapVoice.aidl](https://github.com/twinksoftware/gearslip-sdk/blob/main/sdk/src/main/aidl/app/seb3thehacker/gearslip/api/IMapVoice.aidl)
into `src/main/aidl/app/seb3thehacker/gearslip/api/` unchanged, and declare the action below under
`<queries>`.

Bind the service that answers `app.seb3thehacker.gearslip.action.MAP_VOICE` in the host's
package. Your `CarContext` names the host in `getHostInfo()`. `version()` tells you which version of
the interface Gearslip speaks.

Before each prompt, call `claim()`. It answers the directions channel's sample rate and channel
count, or an empty array when the car can't take your voice now; play the prompt yourself then.
An answer that isn't empty silences Gearslip's own spoken turns while your app is the one shown
in the car.

Then create a pipe, pass its read end to `speak()`, and write the prompt to the write end as
16-bit little-endian PCM in that format, at the pace it plays, about 100 ms ahead. Close it
when the prompt ends. To cut a prompt off, start the next one: a newer prompt replaces one still
playing. Gearslip opens the directions stream when sound arrives and closes it once the car has
played the last of it, so the car ducks the music only while you speak. A pipe left open with
nothing written for two seconds ends its prompt.

Only the app Gearslip shows in the car may call the service. `speak()` answers false when
Gearslip refuses the prompt, for the same reasons `claim()` answers empty. Play it on the phone
then.

---

## Media apps

Gearslip draws the media UI itself: browsing, artwork, lyrics, transport controls and a
now-playing pill in the nav bar. Your app supplies a browse tree and a media session.

Gearslip lists a media app when it exports a `MediaBrowserService` **and** declares the Android
Auto meta-data. Both halves are required, because the service alone also appears on phone-only
players that expose a browser to Bluetooth and Wear:

```xml
<application>
    <meta-data
        android:name="com.google.android.gms.car.application"
        android:resource="@xml/automotive_app_desc" />
</application>
```

```xml
<!-- res/xml/automotive_app_desc.xml -->
<automotiveApp>
    <uses name="media" />
</automotiveApp>
```

Publish playback state, metadata, duration and artwork through your `MediaSession`, and support
play, pause, next, previous and seek. Gearslip reconnects to the app the driver used last and
can start it playing on connection.

---

## Messaging apps

Gearslip shows conversations from the notifications your app already posts, as Android Auto
does. Your app needs no car screen of its own.

Gearslip lists a messaging app when its car descriptor declares notifications:

```xml
<!-- res/xml/automotive_app_desc.xml -->
<automotiveApp>
    <uses name="notification" />
</automotiveApp>
```

Reference it from the same `com.google.android.gms.car.application` meta-data that a media app
uses. Opening your tile on the car screen shows your recent conversations.

### Posting messages

Post each conversation as a `MessagingStyle` notification. Gearslip reads the conversation
title, each message's sender and text, and whether the chat is a group, and shows the last eight
messages. Leave the sender empty on the phone owner's own messages; Gearslip treats a message
with no sender as one the driver sent.

Gearslip reads new messages aloud and lets the driver reply by voice or with a quick reply. For
that, attach two actions, either to the notification or to its `WearableExtender`:

- **Reply:** an action carrying a `RemoteInput` that allows free-form input. Gearslip fills it
  with the driver's reply and fires the action's intent.
- **Mark as read:** an action with `SEMANTIC_ACTION_MARK_AS_READ`. Gearslip shows a Mark read
  button when you provide it.

### Which notifications interrupt the driver

Gearslip pops up a card for a conversation, a notification with a reply action, or a
notification in the `msg`, `missed_call`, `alarm`, `reminder` or `event` category. A channel
below default importance never pops up. Every other notification waits quietly on the
dashboard.

Gearslip drops these altogether:

- ongoing notifications and group summaries;
- the `transport`, `progress`, `service`, `sys` and `navigation` categories; and
- media notifications, because the player already shows them.

---

## Gearslip apps

This section specifies protocol version 1.

A Gearslip app describes a screen and lets Gearslip render it in Compose, using the car's theme,
the driver's chosen scale and the current day or night state. Your app draws nothing and receives
no surface. Everything the driver sees comes from the model below, which means your screen
matches the rest of the car UI and cannot be made unreadable.

Write a Gearslip app to reach the parts of the car UI the Car App Library does not cover. Write a
templated app if you need to draw a map, because version 1 lends no surface.

### Discovery

Export a service with the Gearslip action, require Gearslip's bind permission, and declare the
protocol version it speaks:

```xml
<service
    android:name=".GearslipService"
    android:exported="true"
    android:permission="app.seb3thehacker.gearslip.permission.BIND_APP">
    <intent-filter>
        <action android:name="app.seb3thehacker.gearslip.APP" />
    </intent-filter>
    <meta-data
        android:name="app.seb3thehacker.gearslip.version"
        android:value="1" />
</service>
```

Gearslip scans for these services once per car session and shows each one as a tile in the
launcher, under your application's own label and icon. To override either on the car screen, add
`app.seb3thehacker.gearslip.label` or `app.seb3thehacker.gearslip.icon`.

Gearslip binds to any app that declares this service. It asks the driver for nothing, exactly as
a head unit asks nothing before running an Android Auto app.

Only apps signed with Gearslip's key hold the bind permission, so no other app on the phone can
bind your service and read your screens. Gearslip skips a service that doesn't require it. The
SDK also checks that the caller is signed with the certificate in
[Letting Gearslip in](#letting-gearslip-in). To test with a Gearslip you signed yourself, add
your key's digest to `trustedHosts`.

Gearslip binds your service when the driver opens your tile and unbinds it when they leave. Keep
no state that a rebind cannot rebuild.

### The interface

The [Gearslip SDK](https://github.com/twinksoftware/gearslip-sdk) holds these three files, a base
service that answers the handshake, and builders for the screen model. It is licensed under
Apache-2.0, so a closed-source app can use it too. Add it from JitPack:

```kotlin
// settings.gradle.kts: repositories { maven("https://jitpack.io") }
implementation("com.github.twinksoftware:gearslip-sdk:1.1.0")
```

Then extend `GearslipAppService` and return a screen from `onGetScreen`. The SDK's sample app
uses every part of version 1.

To write the binder side yourself, copy these files into
`src/main/aidl/app/seb3thehacker/gearslip/api/`.

```aidl
// IGearslipApp.aidl
package app.seb3thehacker.gearslip.api;

import app.seb3thehacker.gearslip.api.IGearslipHost;
import app.seb3thehacker.gearslip.api.IScreenCallback;

interface IGearslipApp {
    /** Return the highest version both sides speak. Gearslip passes the version it offers. */
    int negotiate(int hostVersion);

    void onCreate(IGearslipHost host);
    void onStart();
    void onStop();

    /** Describe the current screen. Answer through the callback, on any thread. */
    void getScreen(IScreenCallback callback);

    void onAction(String actionId);
    void onTextInput(String fieldId, String text);
}
```

```aidl
// IGearslipHost.aidl
package app.seb3thehacker.gearslip.api;

interface IGearslipHost {
    /** Tell Gearslip the screen changed. It calls getScreen again. */
    void invalidate();

    /** Open the car keyboard. The result arrives at onTextInput. */
    void requestTextInput(String fieldId, String prompt, String initialText);

    String getEnvironment();
    String getNowPlaying();

    /** One of play, pause, toggle, next, previous. */
    void mediaCommand(String command);

    /** Leave the app and return to the launcher. */
    void finish();
}
```

```aidl
// IScreenCallback.aidl
package app.seb3thehacker.gearslip.api;

interface IScreenCallback {
    void onScreen(String screenJson);
    void onError(String message);
}
```

### Versioning

Gearslip calls `negotiate` first, passing the version it offers. Return the highest version you
also speak. Gearslip uses that version for the rest of the connection and drops the app when the
answer exceeds what it offered. This mirrors how Gearslip negotiates car API levels with
templated apps, and it lets either side move first.

Version 1 is the only version. Reject anything you do not recognise by returning 1.

### Lifecycle

1. Gearslip binds your service and calls `negotiate`.
2. Gearslip calls `onCreate`, handing you the host interface. Keep it.
3. Gearslip calls `onStart`, then `getScreen`.
4. You answer through `onScreen`. Gearslip renders it.
5. The driver taps something. Gearslip calls `onAction` with that element's id.
6. Your screen changes, so you call `invalidate`. Gearslip calls `getScreen` again.
7. The driver leaves. Gearslip calls `onStop` and unbinds.

Every call arrives on a binder thread. Answer `getScreen` promptly; Gearslip shows the previous
screen until you do. Gearslip coalesces repeated `invalidate` calls.

### The screen model

Answer `getScreen` with a JSON object.

```json
{
  "protocol": 1,
  "type": "list",
  "title": "Stations",
  "items": [
    { "id": "r6", "title": "BBC Radio 6", "subtitle": "Music", "icon": "play" },
    { "id": "r4", "title": "BBC Radio 4", "subtitle": "Speech", "icon": "play" }
  ],
  "actions": [
    { "id": "refresh", "title": "Refresh", "icon": "refresh", "primary": true }
  ]
}
```

`type` takes one of four values:

| Type | Renders as | Uses |
| --- | --- | --- |
| `list` | A vertical list of rows | `items` |
| `grid` | A grid of tiles | `items` |
| `pane` | A short detail pane beside its actions | `items`, `actions` |
| `message` | A single message and its actions | `text`, `actions` |

An item takes `id`, `title`, and optionally `subtitle`, `icon` and `enabled`. Gearslip calls
`onAction` with the item's `id` when the driver taps it. An item with `"type": "input"` renders
as a text field carrying `value`; tapping it opens the car keyboard, and the result arrives at
`onTextInput` under the item's id.

An action takes `id`, `title`, and optionally `icon` and `primary`. Gearslip renders at most two
actions and emphasises the primary one.

`icon` names a built-in glyph: `play`, `pause`, `next`, `previous`, `search`, `settings`, `home`,
`apps`, `notifications`, `info`, `share`, `place`, `favorite`, `add`, `remove`, `refresh`,
`check`, `error`. Version 1 carries no images. Gearslip drops an unknown name and renders the
row without a glyph.

Gearslip shows at most 12 items, or 4 in a pane, and cuts the rest. It shortens a title past 80
characters, a subtitle past 120, and a message past 500, and it ignores an answer larger than
64 KB. Send a screen that fits, rather than one Gearslip has to cut.

### Reading the car

`getEnvironment` returns the car's current state:

```json
{
  "protocol": 1,
  "darkOutside": true,
  "moving": false,
  "frameWidth": 800,
  "frameHeight": 480,
  "densityDpi": 160,
  "batteryPercent": 82,
  "charging": true,
  "vehicle": "Honda"
}
```

`darkOutside` reports whether it is dark out, from the car's night sensor or, when it has none,
the sun's height. The driver can also fix it to day or night. `moving` reports whether the car is
moving, from the car's own speed or, when it sends none, the phone's GPS. Both change during a
session, so read them each time you build a screen rather than caching them.

Treat `moving` as a comfort signal, not a safety guarantee. It reads false when neither source
has a fresh reading, as can happen in a tunnel or a car park.

### Controlling media

`getNowPlaying` returns what the car is playing, whichever app owns it:

```json
{ "title": "Sleepwalk", "artist": "Santo & Johnny", "playing": true, "durationMs": 142000 }
```

It returns `{}` when nothing is playing.

`mediaCommand` sends one of `play`, `pause`, `toggle`, `next` or `previous` to that app. Both
work regardless of which app is playing, so use them to put transport controls on your own
screen. Ship audio through a media app instead of driving these.

### Text input

A phone keyboard cannot appear on the car's virtual display, so Gearslip draws its own. Call
`requestTextInput` with a field id, a prompt and any existing text. Gearslip opens the keyboard
and calls `onTextInput` as the driver types, so treat each call as the current contents rather
than a final answer.

The car keyboard locks while the car moves, so give the driver a way to use your app without
typing.

### What version 1 leaves out

Version 1 lends no surface, so no Gearslip app draws its own pixels. It carries no images beyond
the built-in glyphs. It places apps only in the launcher; contributing a dashboard card or a
home-screen pane comes later. Anything that needs its own rendering belongs in a templated app.

---

## Gearslip assistants

This section specifies assistant protocol version 1. It counts separately from the version of
the screen protocol above.

An assistant answers what Gearslip's own voice commands can't. Gearslip turns speech into text
on the phone and tries its own commands first. When none match, it sends the text to the one
assistant the driver picked, then speaks the answer or runs it as a command. An app can have a
screen, an assistant, or both.

The [Gearslip SDK](https://github.com/twinksoftware/gearslip-sdk) does the work below for you:
extend `GearslipAssistantService` and override one method.

### Declaring an assistant

Export a service with the assistant action, require Gearslip's bind permission, and declare the
protocol version:

```xml
<service
    android:name=".MyAssistant"
    android:exported="true"
    android:permission="app.seb3thehacker.gearslip.permission.BIND_APP">
    <intent-filter>
        <action android:name="app.seb3thehacker.gearslip.ASSISTANT" />
    </intent-filter>
    <meta-data
        android:name="app.seb3thehacker.gearslip.version"
        android:value="1" />
</service>
```

The driver sees the service's label and icon, or your application's if the service has none.
The `label` and `icon` entries described under [Discovery](#discovery-1) override both.

The driver picks an assistant under Voice assistant in Sound and voice. Before turning yours on,
Gearslip shows its name and package and says that your app will receive the text. Gearslip
remembers the certificate your app is signed with. If a copy signed with another key replaces
it, Gearslip turns the assistant off until the driver turns it on again.

### The binder interface

```
interface IGearslipAssistant {
    int negotiate(int hostVersion);
    oneway void ask(String requestId, String requestJson, IAssistantCallback callback);
    oneway void cancel(String requestId);
}

oneway interface IAssistantCallback {
    void onAnswer(String requestId, String answerJson);
    void onError(String requestId);
}
```

Both live in the package `app.seb3thehacker.gearslip.api`. Gearslip calls `negotiate` first, as
it does for screens. `cancel` means Gearslip no longer wants the answer. `onError` carries no
reason, because a reason could repeat the driver's words.

The request:

```json
{
  "protocol": 1,
  "text": "is the garage open",
  "language": "en",
  "conversationId": "c1",
  "canRunCommands": true
}
```

- `text` is what the driver said. You never get audio, location, contacts, or car data.
- `language` is a BCP 47 tag.
- `conversationId` is the one from your last answer. Gearslip sends it only when the driver is
  replying to your question.
- `canRunCommands` says whether you may answer with `run`.

The answer holds either `say` or `run`:

```json
{ "protocol": 1, "say": "Which door?", "conversationId": "c1", "expectsReply": true }
```

```json
{ "protocol": 1, "run": "next song" }
```

- `say` is spoken to the driver. Gearslip cuts it at 1,000 characters.
- `run` is a Gearslip command, worded as the driver would say it, in 200 characters at most.
  Gearslip runs it once and never sends it back to you.
- `expectsReply` opens the microphone once more after `say`. If the driver replies with one of
  Gearslip's own commands, Gearslip runs it, and you don't hear the reply.

### Limits

- You have 20 seconds to answer, starting your app included. After that, or if your app crashes
  or calls `onError`, Gearslip tells the driver that your app didn't answer.
- Gearslip drops a late answer, and one that holds both `say` and `run`.
- Gearslip never places a call for an assistant.
- Gearslip binds your service when it has a phrase for you and unbinds it about 30 seconds after
  your answer. Keep no state that a rebind cannot rebuild.
- The driver's words are private. Don't log them.

---

## Cards

A card is a small item in the car's nav bar, beside the next turn and the music: a title, a line
of text, and a picture or GIF. Gearslip makes none of its own. It draws what your app or your
automation sends. Your app needs no screen and no service. Gearslip doesn't have cards in a
release yet.

![A mockup of the car screen with two cards in the nav bar, between the app icons and the clock](screenshots/cards.png)

![Mockups of a card with a title and text, with a picture or GIF, and with a picture alone](screenshots/card-shapes.png)

The first time your app sends a card, the car asks the driver whether to allow it, once the car is
parked. Until then `show` answers `off`, and Gearslip holds the card to show if the driver allows
it. Your app then has a line in Gearslip's Nav bar settings, where the driver can rank it or turn
it off.

### The fields

| Extra | What it holds |
| --- | --- |
| `id` | Names the card, in 64 characters at most. Sending the same id replaces the card. Without one, the id is `card`. |
| `title` | 40 characters at most. |
| `text` | 80 characters at most. |
| `seconds` | How long the card stays. A day is the most, and the default. |
| `picture` | Apps only. A `content://` address, as a string, from your app's own provider. |

A card needs a title, a text, or a picture. Gearslip cuts longer strings and turns line breaks
into spaces.

### From an app

With the [Gearslip SDK](https://github.com/twinksoftware/gearslip-sdk), from version 1.1.0:

```kotlin
GearslipCards.show(context, "laundry", "Laundry", "Done in 5 minutes", seconds = 600)
GearslipCards.remove(context, "laundry")
```

Without it, call Gearslip's provider:

```kotlin
val extras = Bundle().apply {
    putString("id", "laundry")
    putString("title", "Laundry")
    putString("text", "Done in 5 minutes")
}
val answer = contentResolver.call(
    Uri.parse("content://app.seb3thehacker.gearslip.cards"), "show", null, extras,
)?.getString("result")
```

To take the card away, call `remove` with its `id`. Android needs this in your manifest before
your app can see Gearslip. The SDK adds it for you.

```xml
<queries>
    <package android:name="app.seb3thehacker.gearslip" />
</queries>
```

A debug build of Gearslip uses the package `app.seb3thehacker.gearslip.dev`, so its provider is
`app.seb3thehacker.gearslip.dev.cards`.

The answer is one of these:

| Result | Meaning |
| --- | --- |
| `shown` | Gearslip has the card. |
| `shown_without_picture` | Gearslip has the card but couldn't read the picture. |
| `removed` | The card is gone. |
| `off` | The driver hasn't allowed your app's cards yet, or has turned them off. |
| `empty` | There was nothing to show. |

If Gearslip isn't installed, or is too old for cards, the call throws. The SDK returns
`CardResult.UNAVAILABLE` instead.

### Pictures

Put the file behind a provider of your own, such as a `FileProvider`, and let Gearslip read it
before you send the card. The SDK does the second step for you.

```kotlin
grantUriPermission("app.seb3thehacker.gearslip", uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
extras.putString("picture", uri.toString())
```

A picture can be up to 2 MB and 2048 pixels on a side. Gearslip scales it down to fit the bar.

### Behaviour

- **While the car moves, a GIF shows its first frame.** Text still updates.
- A tap on the card opens your app's car screen, if it has one, and otherwise does nothing.
- Each app can have three cards. A fourth pushes out the oldest.
- The bar redraws once a second at most, so don't send updates faster than that.
- When the bar runs short of room, the lowest card in the driver's order gives way first. A call
  always comes first.
- Gearslip keeps cards in memory only. When a car connects, it broadcasts
  `app.seb3thehacker.gearslip.action.CARDS_WANTED` to each app whose cards are on. Answer with a
  fresh card:

```xml
<receiver android:name=".CardsWanted" android:exported="true">
    <intent-filter>
        <action android:name="app.seb3thehacker.gearslip.action.CARDS_WANTED" />
    </intent-filter>
</receiver>
```

### From Tasker

Automation apps send a broadcast instead. A broadcast doesn't say who sent it, so all of them
share one switch, **Tasker and other automation apps**, which starts off. These cards hold text
only.

In Tasker, add a **Send Intent** action:

| Field | Value |
| --- | --- |
| Action | `app.seb3thehacker.gearslip.action.SHOW_CARD` |
| Extra | `id:laundry` |
| Extra | `title:Laundry` |
| Extra | `text:Done in 5 minutes` |
| Package | `app.seb3thehacker.gearslip` |
| Target | Broadcast Receiver |

Fill in **Package**, or Android won't deliver the broadcast. To remove the card, send
`app.seb3thehacker.gearslip.action.REMOVE_CARD` with the same `id`.

The same from a shell:

```
am broadcast -p app.seb3thehacker.gearslip -a app.seb3thehacker.gearslip.action.SHOW_CARD \
  -e id laundry -e title Laundry -e text "Done in 5 minutes" -e seconds 600
```

---

## Sending commands to Gearslip

Any app can hand Gearslip's assistant a command. Gearslip runs it as if the driver had said it
and answers aloud in the car. Use it from Tasker, a home automation app, or another voice
assistant. Commands reach Gearslip only while a car is connected, and only after the driver
turns on Commands from other apps in Sound and voice. Gearslip never places a phone call this
way, so no app can dial out through it.

Send a broadcast, which suits automation apps:

```
am broadcast -p app.seb3thehacker.gearslip -a app.seb3thehacker.gearslip.action.COMMAND -e text "play jazz"
```

Or open a link, which suits assistants:

```
gearslip://command?text=navigate%20to%20work
```

The text is what the driver would say, up to 300 characters. Say "help" in the car for the
full list of commands.

## Works with Gearslip

Once your app runs well on Gearslip, say so in two places: your manifest and your README.

### In your manifest

Add these lines to `<application>`:

```xml
<meta-data
    android:name="app.seb3thehacker.gearslip.works_with"
    android:value="true" />
<meta-data
    android:name="app.seb3thehacker.gearslip.about"
    android:resource="@string/gearslip_about" />
```

Gearslip then marks your app "Works with Gearslip" in its Recommended apps list and on your app's
page in Gearslip. An installed app with the flag gets its own place at the top of the list.

The second entry is optional. It gives your page one sentence on what your app does in the car,
such as "Spots trackers and cameras nearby." Write it in place with `android:value` if you have no
string resource for it.

The flag is a label. Gearslip finds and runs your app the same way with or without it.

A Gearslip app (see "Gearslip apps" above) needs no flag. Gearslip marks it on its own.

### In your README

Add the badge. The wide one suits a download section or a website:

[![Works with Gearslip](badge/works-with-gearslip-wide.svg)](https://twinksoftware.github.io/gearslip/works-with/?app=com.example.yourapp)

```markdown
[![Works with Gearslip](https://raw.githubusercontent.com/twinksoftware/gearslip/main/docs/badge/works-with-gearslip-wide.svg)](https://twinksoftware.github.io/gearslip/works-with/?app=com.example.yourapp)
```

The flat one fits in a row of README badges:

[![Works with Gearslip](badge/works-with-gearslip.svg)](https://twinksoftware.github.io/gearslip/works-with/?app=com.example.yourapp)

```markdown
[![Works with Gearslip](https://raw.githubusercontent.com/twinksoftware/gearslip/main/docs/badge/works-with-gearslip.svg)](https://twinksoftware.github.io/gearslip/works-with/?app=com.example.yourapp)
```

Put your package name after `app=`. On a phone with Gearslip, the link opens your app's page in
Gearslip. Anywhere else, it opens a web page about Gearslip.


---

## Further reading

- [README.md](../README.md) - what Gearslip is.
- [CONTRIBUTING.md](../CONTRIBUTING.md) - how to build Gearslip and report bugs.
- [Android for Cars App Library](https://developer.android.com/training/cars/apps) - the
  reference for templated apps.
