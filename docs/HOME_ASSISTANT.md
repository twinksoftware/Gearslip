# Home Assistant voice assistant

Gearslip can send locally recognized speech to your existing Home Assistant assistant.
Home Assistant chooses the conversation agent, LLM provider, instructions, tools, and voice.
No Home Assistant Companion app, Google Assistant, Gemini, or Google Play Services is required.
The speech recognizer remains Gearslip's sherpa-onnx engine with Kroko and the optional final
Canary or Parakeet model. Any recognizer already selected in Gearslip still works.

## Set up the assistant

On the phone, open **Car → Sound and voice → Voice assistant** on the home screen. Configure while parked.

1. Choose **Built-in**, **Home Assistant**, or **Hybrid**. Built-in remains the default and
   retains Gearslip's existing command interpreter and optional OpenAI-compatible server.
   Home Assistant sends all assistant utterances to your server. Hybrid first handles explicit
   automotive commands locally, then sends unrecognized requests to Home Assistant.
2. Enter your Home Assistant base URL, such as `https://ha.example.com` or
   `http://192.168.1.20:8123`. LAN and VPN addresses work when reachable from the phone. An
   Android Auto wireless connection must still provide a route to your LAN, VPN, or public server.
3. In Home Assistant, open your profile's **Security** section and create a **Long-Lived
   Access Token**. Copy it into **Replacement access token**. Do not use your login password.
   Use a dedicated non-administrator Home Assistant user with the permissions you need.
4. Tap **Save, test connection, and discover agents**. This saves the settings, authenticates,
   and lists agents and Assist pipelines without executing a conversation. Choose an agent,
   or enter its entity ID manually if discovery is unavailable. Save after changing the choice.
5. For Android TTS or text-only replies, set the conversation agent and language explicitly.
   Home Assistant agent entity IDs start with `conversation.`; they are not LLM model names.
6. Optionally choose a routing prefix, conversation memory, expiration, and automatic follow-up.
   Save, then close the dialog.

Leaving the token field empty keeps the saved credential. **Remove saved token** deletes it
on the next save. Tokens are encrypted with an Android Keystore AES-GCM key in app-private
preferences, excluded from Android backups, and never included in the printable configuration.
The token field is always masked and the configuration dialog blocks screenshots. Invalidated
or unavailable keys require unlocking the phone or replacing the token. Uninstalling the app
removes the credential and key. Revoke a token in Home Assistant when it is no longer needed.

Use HTTPS with a normally trusted certificate for remote access. For private servers, use a
trusted reverse proxy/certificate or a trusted VPN. Gearslip does not bypass certificate checks
or trust arbitrary self-signed certificates. Plain HTTP is supported for trusted private
networks; it sends credentials and speech without encryption. Avoid exposing HTTP publicly.
URLs containing embedded credentials, query parameters, or fragments are rejected. Redirects
are rejected so the token cannot be forwarded to another server.

## Commands and context

In Hybrid mode, `Play an album`, `Navigate to Zürich`, `Open settings`, media controls, calls,
app launching, vehicle data, help, and the existing swear-back response stay local. A native
command that cannot complete returns its local explanation instead of being sent to a second
assistant. Otherwise `Turn on the bedroom lights` goes to Home Assistant. With prefix `GLaDOS`,
`GLaDOS, What's the temperature of my server?` bypasses local command matching. Prefix matching
is case-insensitive and requires a word boundary; only the prefix and its separating punctuation
are removed. The remaining text keeps capitalization, punctuation, and Unicode.

Hybrid uses exact utterances for broad media, screen, time, and weather keywords. Thus `What
happens next?`, `Stop the bedroom fan`, and `What are my thermostat settings?` do not trigger
skip, pause, or car settings. Automotive phrasing is English, as in the existing interpreter.
Use an explicit prefix for an ambiguous request that starts like a car command. The full
Built-in interpreter keeps its existing matching rules. Third-party app command links retain
the existing Built-in permission boundary and do not forward their text to Home Assistant.

Conversation IDs stay in memory, isolated by server, agent/pipeline, voice, and other configuration.
They expire after 1–60 minutes (5 by default). Say `Reset conversation`, or use **Clear
conversation history**, to forget the local ID. Cancel, disconnect, settings changes, message
dictation, and process restart also discard it. Clearing history does not delete Home Assistant's
own records. Home Assistant's integration controls the context it retains remotely.

Automatic follow-up is off by default. When enabled, Gearslip listens again only if Home
Assistant returns `continue_conversation`, after successful speech playback and a short pause.
There are at most three automatic follow-ups per button press. Calls, message dictation,
cancellation, and disconnection prevent reopening. Text-only replies do not reopen the mic.
Cancelling a network request cannot undo an action the server has already executed. Gearslip
never automatically retries a conversation after an ambiguous failure.

## Use a custom Home Assistant voice

Choose **Home Assistant TTS**, then select an Assist pipeline or enter its ID. Blank uses
Home Assistant's preferred pipeline. In Home Assistant's voice assistant settings, configure
that pipeline with your existing conversation agent and TTS engine/voice, such as Piper with
`glados-portal2`. Gearslip respects that pipeline's agent and language; the REST agent and
language fields are hidden while pipeline speech is selected.

Gearslip sends the recognized text through one WebSocket pipeline run, from **intent** to
**tts**. It never uploads microphone audio for this integration. It extracts the response
from `intent-end`, retrieves the audio URL from `tts-end`, and downloads audio only from the
configured server's origin. The pipeline is the only conversation execution in this mode;
Gearslip does not issue an additional REST conversation call for speech generation.

If audio generation, retrieval, or playback fails after an intent response arrives, Gearslip
speaks the returned text with Android TTS. It never repeats the intent. Without an Android
TTS engine, the text remains visible. **Text only** keeps the response visible until dismissed.

Remote audio uses Android MediaPlayer with capturable media attributes and the existing
CarAudio output route. VoiceFocus pauses music during playback. When CarAudio capture is off,
Android routes speech through the phone's normal media output (including Bluetooth). When
capture is enabled, its existing consent and head-unit routing requirements apply. Validate
speaker routing on your own receiver before relying on it in a vehicle.

## Architecture and implementation files

- `assistant/ConversationBackend.kt`: transport-independent replies, modes, and configuration.
- `assistant/HomeAssistantBackend.kt`: cancellable OkHttp REST and WebSocket transports,
  discovery, strict URL validation, bounded responses/audio, timeouts, safe errors, and TTS fallback.
- `assistant/ConversationRouter.kt`, `AssistantRouter.kt`, and `HybridRouting.kt`: independent
  routing policy, native command adapter, and explicit prefix/keyword rules.
- `assistant/AssistantSession.kt`: expiring context with generation checks for concurrent or stale replies.
- `assistant/AssistantSettings.kt`: persistent non-secret configuration and Keystore credentials.
- `car/AssistantCommands.kt`: typed Handled/Unrecognized results, with strict Hybrid matching.
- `car/CarAssistant.kt`, `CarUi.kt`, `CarSettings.kt`, and `VoiceReply.kt`: request claiming,
  lifecycle cancellation, response states, playback, focus, and dictation isolation.
- `car/AssistantOverlay.kt`: visible thinking feedback and text responses.
- `ui/HomeAssistantSettings.kt` and `HomeCarSettings.kt`: native Material 3 configuration.
- English strings, Gradle dependencies, privacy policy, JVM tests, and Android instrumentation tests.

Network work and credential encryption run off the UI thread. Each pending command can be
claimed by one car screen only. Collection cancels superseded requests; identity, settings
revision, utterance generation, and conversation generation guards reject stale completions.
Dictation uses its original callbacks and never enters the conversation router.

Connection timeout is 10 seconds, response timeout 90 seconds, and total request/pipeline
budget 95 seconds. Audio downloads are limited to 12 MiB and JSON messages to 1 MiB. A playback
watchdog falls back after two minutes. The client uses the upstream OkHttp version catalog;
no Google service dependency was added.

## Build and test

Use JDK 21 and the Android SDK. This upstream revision uses compile/target SDK 37, Android
Gradle Plugin 9.1.1, Gradle 9.3.1, and minimum Android 12 (API 31). The Gradle daemon toolchain
is already configured upstream. Accept SDK licenses and set `ANDROID_HOME` or `local.properties`.

```sh
./gradlew :gearslip:assembleDebug
./gradlew :gearslip:testDebugUnitTest --tests '*assistant*'
./gradlew :gearslip:lintDebug
./gradlew :gearslip:assembleDebugAndroidTest :gearslip:connectedDebugAndroidTest
```

The APK is `build/Gearslip-debug.apk`; the original is under
`build/gearslip/outputs/apk/debug/`. It installs as `app.seb3thehacker.gearslip.dev` beside the
release app. This does not bypass the upstream shared signature-permission constraint:
if Android reports a certificate conflict with an existing Gearslip installation, use an
isolated device/profile or the matching signing key. Do not uninstall a personal app to fix it.
`-PnoR8` is available upstream for quicker development builds.

MockWebServer tests cover REST, authentication, invalid URLs, errors, timeouts, cancellation,
non-retry, pipeline events, origin protection, discovery, and TTS fallback. Independent tests
cover routing, default selection, configuration serialization, session expiration/isolation,
reset, and stale responses. Device tests exercise Keystore encryption, corrupted credentials,
reload, command claiming, dictation cancellation, strict routing, and visible text-only replies.

For opt-in live testing, set `HA_TEST_CONFIG` to an app-private test file outside the repository
containing `url`, `token`, `agent`, and `pipeline`. Set file permissions to 0600. The JVM
`RealHomeAssistantTest` executes harmless conversation/context and pipeline-audio requests.
For the Android live test, place that file at `files/ha-test-private.json` in the debug app's
private directory with `adb shell run-as`, then run the instrumentation suite. It exercises
real discovery, pipeline execution, download, decoding, and playback completion. It deletes
the private test file and clears the saved token afterward. These tests are skipped without
explicit local credentials. Never place live tokens in test sources, APK assets, or Gradle arguments.

See [the agent validation report](HOME_ASSISTANT_VALIDATION.md) for actual results and upstream failures. No physical
vehicle, steering-wheel hardware, car microphone, Bluetooth audio, or head-unit capture result
should be inferred from emulator tests. Speech model downloads remain the existing setup step;
this integration does not bundle or replace those models.

## API references

The implementation follows Home Assistant's [Conversation API](https://developers.home-assistant.io/docs/intent_conversation_api/),
[Assist pipelines](https://developers.home-assistant.io/docs/voice/pipelines/), and
[Authentication API](https://developers.home-assistant.io/docs/auth_api/). Discovery uses the
official `conversation/agent/list` and `assist_pipeline/pipeline/list` WebSocket commands.

## Dependency licenses

The runtime transport uses [OkHttp](https://github.com/square/okhttp) and its transitive
dependency [Okio](https://github.com/square/okio), both under Apache License 2.0. The existing
AGPL-3.0 project license applies to this integration. Test-only MockWebServer uses the same
OkHttp license; JSON-java uses its upstream public-domain dedication. No new speech models
or model licenses are introduced.

## AI contribution credit

[Codex](https://github.com/codex), OpenAI’s AI coding agent, implemented this integration and performed the documented
automated tests, live-server checks, and emulator operations. No human code review or
human-operated testing has been performed. Vehicle and acoustic validation remain untested.
