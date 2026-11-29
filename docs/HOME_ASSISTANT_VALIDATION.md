# Home Assistant integration validation

Validated on Fedora Linux on November 29, 2026. The local branch is
`feature/home-assistant`, based on upstream `experimental` at `69e15fa`.

**Agent-tested only. No human code review or human-operated testing has been performed.**
Implementation, automated testing, and emulator operation were performed by OpenAI Codex, an AI coding agent. Human and maintainer review remain necessary.

## Results

| Check | Actual result |
| --- | --- |
| Debug APK assembly with upstream default R8 shrinking | Passed |
| Install and cold launch on isolated Android 15 AOSP emulator | Passed |
| New assistant JVM tests | 30 passed, including the opt-in real Home Assistant test |
| Full JVM suite | 139 tests: 138 passed, 1 existing upstream failure |
| Android instrumentation with R8 | 6 passed, 0 skipped, 0 failed |
| Lint | 145 existing errors; no new errors compared by issue ID, file, and message against clean upstream |
| Real authentication and discovery | Passed against the authorized Home Assistant installation |
| Existing DeepSeek agent | Harmless query returned speech text, a response type, and a conversation ID |
| GLaDOS multi-turn REST conversation | Passed; returned context recalled the test word and retained its conversation ID |
| GLaDOS Assist pipeline | Passed; intent-to-TTS events produced response text and downloadable MP3 |
| Android remote audio | Download, decoding, playback completion, cancellation, and temporary-file cleanup passed |
| Token storage | Real Android Keystore encryption, reload, corruption rejection, replacement, and removal passed |
| Settings UI | Opened on emulator; token control has password semantics; screenshot capture shows a protected black application window |
| Physical car, steering-wheel hardware, live car/phone microphone, Bluetooth speakers, head-unit audio capture | Not performed |

The emulator ran with audio output disabled. MediaPlayer completion confirms the Android
playback path, not an audible assessment of the voice or a vehicle routing test. The voice
configuration discovered on the real server was Piper `glados-portal2`. Harmless conversation
queries were used; no physical device commands or Home Assistant configuration changes were made.
No isolated Home Assistant container was needed because the authorized real server was available.

## Automated coverage

MockWebServer covers successful REST requests and exact text/context payloads, fresh sessions,
401/403 authentication failures, invalid URLs, malformed JSON, Home Assistant intent errors,
HTTP failures, network unavailability, timeouts, cancellation, caller cancellation, disabled
retries, rejected redirects, official discovery commands, pipeline intent/TTS events, failed
TTS fallback, and rejection of audio on an untrusted origin. Request counts verify that speech
fallback does not execute the intent twice.

Session and routing tests cover persisted configuration encoding and defaults, context reset,
expiration, server/agent isolation, disabled memory, concurrent and stale responses, explicit
prefixes, punctuation/case/Unicode preservation, backend selection, native commands while
Home Assistant is unavailable, third-party command restrictions, exact automotive controls,
UI commands, and the swear-back response.

Android instrumentation covers encrypted credentials and settings reload, credential
corruption, command claiming/cancellation, starting dictation without creating a conversation
command, smart-home questions containing broad automotive keywords, visible text-only replies,
and real discovery, pipeline audio playback, cancellation, and file cleanup. It does not test
transcription accuracy with a physical microphone or automatic follow-up under real acoustic
conditions. Kroko, Canary, Parakeet, CarMic, and their selection/loading behavior remain unchanged.

## Publication privacy preparation

The publication branch replaces user-specific fixture examples with generic names and Unicode
text. A fresh focused JVM run passed all 29 deterministic assistant tests; the optional live
server test was skipped because no private credentials were provided for that rerun. Production
application code is unchanged from the fully validated build above.

The committed demo contains solid black name redactions in the request and reply. Its distinct
frames were checked with OCR after redaction. Raw recordings, logs, private server URLs, real
entity IDs, account credentials, and APK/signing artifacts are excluded from this submission.
The records below summarize the agent-operated checks without publishing private test data.

## Existing upstream failures

`CarDensityTest.aSavedDensityGearslipDoesNotOfferFallsBackToTheCar` expects density 201 to
fall back to 0, while upstream now accepts custom densities from 60 through 480. The same
failure was reproduced in a separate clean checkout of `69e15fa`: 9 density tests, 1 failure.
This integration leaves that unrelated behavior and test unchanged.

Clean upstream lint reports the same 145 errors, including existing missing-permission,
API-level, and Compose issues. The integration initially introduced two InputStream API-level
errors; these were fixed with bounded stream reads compatible with API 31. The final lint
error set adds no issues. The combined verification command therefore exits nonzero because
of upstream failures, despite successful APK and instrumentation tasks. These failures are
not suppressed or hidden with a new lint baseline.

## Build and test fixes

Instrumentation exposed a pre-existing APK naming collision: both the app and instrumentation
APK lived below folders named `debug`. The copy task now writes `Gearslip-debug.apk` and
`Gearslip-debug-androidTest.apk` separately, so the installable output contains the actual app.

The upstream debug build shrinks shared Kotlin code, which initially removed runtime classes
needed only by AndroidJUnitRunner. Debug-only keep rules preserve the shared Kotlin and
coroutine runtime for instrumentation. Tests use explicit arguments where R8 removes unused
Kotlin default-argument helpers. Release shrinking is unchanged. All six device tests then
passed against the R8 build, including the live server and remote audio test.

The emulator's software GPU renderer crashed on this Fedora host. A fresh isolated AVD using
host GPU rendering booted successfully with KVM; no existing AVD or personal device was erased.
LIVI 10.5.0 for Linux x64 was downloaded and extracted, its packaged UI was invoked, and its
native Android Auto transport/manager sources were investigated. No Android Auto connection
was established between LIVI and the emulator. No receiver or physical-car end-to-end result
is claimed.

## Reproduce the checks

Follow `HOME_ASSISTANT.md` for toolchain and private live-test setup. The relevant commands are:

```sh
HA_TEST_CONFIG=/private/path/ha-test.json ./gradlew \
  :gearslip:testDebugUnitTest :gearslip:lintDebug \
  :gearslip:assembleDebug :gearslip:connectedDebugAndroidTest --continue

./gradlew :gearslip:assembleDebug
```

The live test file is outside the repository with mode 0600. Android live testing uses the
same data in the debug app's private `files/ha-test-private.json`, placed there after installing
the app and before running the instrumentation task. The tests delete that file and clear the
saved credential. Without explicit credentials, the live tests skip. Local test credentials
are excluded from the source, commits, APK, reports, and delivery artifacts.

The app APK is produced at `build/Gearslip-debug.apk`. It is signed with a local Android debug key,
uses package `app.seb3thehacker.gearslip.dev`, and targets API 37 with minimum API 31. The AOSP
emulator used API 35. Only an isolated emulator was installed to; no personal app was removed.

## Files changed

Paths below are relative to the repository root.

```text
PRIVACY.md
README.md
docs/HOME_ASSISTANT.md
docs/HOME_ASSISTANT_VALIDATION.md
docs/demos/HOME_ASSISTANT_DEMO.md
docs/demos/home-assistant-redacted.mp4
docs/screenshots/home-assistant-redacted.png
gearslip/build.gradle.kts
gearslip/proguard-debug.pro
gearslip/src/androidTest/java/app/seb3thehacker/gearslip/assistant/AssistantDeviceTest.kt
gearslip/src/main/java/app/seb3thehacker/gearslip/assistant/AssistantRouter.kt
gearslip/src/main/java/app/seb3thehacker/gearslip/assistant/AssistantSession.kt
gearslip/src/main/java/app/seb3thehacker/gearslip/assistant/AssistantSettings.kt
gearslip/src/main/java/app/seb3thehacker/gearslip/assistant/ConversationBackend.kt
gearslip/src/main/java/app/seb3thehacker/gearslip/assistant/ConversationRouter.kt
gearslip/src/main/java/app/seb3thehacker/gearslip/assistant/HomeAssistantBackend.kt
gearslip/src/main/java/app/seb3thehacker/gearslip/assistant/HybridRouting.kt
gearslip/src/main/java/app/seb3thehacker/gearslip/car/AssistantCommands.kt
gearslip/src/main/java/app/seb3thehacker/gearslip/car/AssistantOverlay.kt
gearslip/src/main/java/app/seb3thehacker/gearslip/car/CarAssistant.kt
gearslip/src/main/java/app/seb3thehacker/gearslip/car/CarSettings.kt
gearslip/src/main/java/app/seb3thehacker/gearslip/car/CarUi.kt
gearslip/src/main/java/app/seb3thehacker/gearslip/car/VoiceReply.kt
gearslip/src/main/java/app/seb3thehacker/gearslip/ui/HomeAssistantSettings.kt
gearslip/src/main/java/app/seb3thehacker/gearslip/ui/HomeCarSettings.kt
gearslip/src/main/res/values/strings.xml
gearslip/src/test/java/app/seb3thehacker/gearslip/assistant/ConversationRouterTest.kt
gearslip/src/test/java/app/seb3thehacker/gearslip/assistant/ConversationSessionTest.kt
gearslip/src/test/java/app/seb3thehacker/gearslip/assistant/HomeAssistantBackendTest.kt
gearslip/src/test/java/app/seb3thehacker/gearslip/assistant/HybridRoutingTest.kt
gearslip/src/test/java/app/seb3thehacker/gearslip/assistant/RealHomeAssistantTest.kt
gradle/libs.versions.toml
```
