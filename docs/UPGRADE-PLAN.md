# Upgrade plan

Owner: Mark, Belgrade. Pixel 8 Pro on GrapheneOS. Amazfit Bip Max: microphone, speaker, rotor motor, 432×514, design width 432, deviceSource `11206915`. Mini app API floor 4.0. Gadgetbridge package `nodomain.freeyourgadget.gadgetbridge.markdev`, repo `github.com/markmarvik/gadgetbridge-dev` branch `mark-dev` at `2714f84a6a`, including [PR #7290](https://codeberg.org/Freeyourgadget/Gadgetbridge/pulls/7290) and voice frame `9cd71ea440` (untested on a device). LIFE `modernise` at `234c1f7` has no companion receiver. That commit’s `applicationId` default is `nodomain.freeyourgadget.gadgetbridge`; LIFE still addresses the markdev package.

## Constraints

`AGENTS.md` forbids wearables, a planner, due lists, Deep Work, and streaks as scores. Keep today’s row and consecutive-day streaks (`HabitStreaks.kt`, `TodayHabitRow.kt`). The companion change allows a BIP Max that only logs and reminds through Gadgetbridge. No health metrics, Zepp cloud, or network speech-to-text. Gadgetbridge may call Android’s `SpeechRecognizer` with no model of its own. LIFE’s `CactusNeedle.transcribe` (Whisper tiny, local) runs only when that hook cannot.

Do not add loopback HTTP. LIFE is the companion `mark-dev` already delivers to.

## 1. Companion channel, notifications, memos

**Feasibility: text and one voice frame already reach a companion. A spoken notification reply does not. Audio is not chunked yet.**

`ZeppOsAppsService.handleJsPayload` reads apps endpoint `0x00a0`. `TYPE_OPEN` (1) is acked inside Gadgetbridge. `TYPE_MESSAGE` (4) is broadcast only when pref `third_party_apps_watch_app_messages` is on and `WatchAppCompanionRegistry` has a package for that MAC and decimal app id. Action `nodomain.freeyourgadget.gadgetbridge.action.WATCH_APP_MESSAGE`, `setPackage` to the companion. Extras: `device`, `appId`, `payload` (canonical base64; unpadded `YQ` is rejected).

LIFE binds and replies with an explicit broadcast, `setPackage` to the markdev id, action `nodomain.freeyourgadget.gadgetbridge.command.SEND_WATCH_APP_MESSAGE`. Extras: `device`, `appId` (`28480`), `payload` (canonical base64), `replyTo` (a `PendingIntent` whose creator is `com.life.app`). `IntentApiReceiver` binds even with no payload, and ignores the command when the opt-in is off. The registry is in memory. The watch must speak first ([zml API](https://zepp-health.github.io/zml/api)).

Voice today is one frame, `TYPE_VOICE_RECORDING` (8). Ten-byte header then raw audio (`ZeppOsJsMessage`): sampleRate u32 big-endian, bitDepth u16 little-endian, channels u8, unused u8, codec u8 (0 PCM, 1 MP3, 2 OPUS). Broadcast `nodomain.freeyourgadget.gadgetbridge.action.WATCH_APP_VOICE_RECORDING` carries `device`, `appId`, `payload` (base64 of the audio only), `sampleRate`, `bitDepth`, `channels`, `codec`. `MAX_BODY_LENGTH` is 393216, so audio past 393206 bytes is dropped and the watch is not told. Chunked transfer is new work in `mark-dev`: numbered type-8 bodies, reassembled before STT or the raw broadcast.

Notification replies stay text. `ZeppOsNotificationService` `NOTIFICATION_CMD_REPLY` (`0x04`) emits `Event.REPLY` only when the phone notification had a reply action. `WantNotifications.show` sets no `RemoteInput`. Voice on the notification screen is blocked ([#7561](https://codeberg.org/Freeyourgadget/Gadgetbridge/issues/7561)). Canned lines stay `ZeppOsCannedMessagesService` endpoint `0x0013`, 16 slots, 140 UTF-8 bytes. Add `RemoteInput` and the five lines Done, Read, Gym, No smoking, Later.

System memos: `ZeppOsVoiceMemosService` endpoint `0x0033`. `ZeppOsCoordinator.supportsAudioRecordings` is true only when the watch reports display item `voice_memos` and BLE file transfer or Wi-Fi FTP. Read that flag on this Bip Max before building a memo pull. If it is set, a downloaded `.opus` joins the same PCM path as type 8. Do not assume the flag.

**Architecture.** LIFE exports a receiver for the message, raw-audio, and text actions. On each process start it sends `replyTo` for app `28480`. It answers `ping` (keep `traceId`, `spanId`, `seqId` on an `hmrpcv1` body), `today`, `toggle`, `memo`, and `queue`, and sends the transcript back as a type-4 message.

**API.** No HTTP. `ping` → `{ok, stt}`. `today` → `{date, habits:[{id, name, done, streak}], wants:[{id, title, due}]}`. `toggle` `{id, clientId}` → `{done, streak}`. `memo` and `queue` `{items:[{clientId, op, id, text}]}` → `{eventId}`. `clientId` lives in a side file. `docs/EXPORT.md` stays schema 1.

**Milestones.**

1. Companion receiver. Test: opt-in on, a `ping` reaches `com.life.app` and the base64 reply is a type-4 frame; opt-in off, nothing is delivered; a new `replyTo` after process death binds again.
2. Notification text. Test: reply `gym` logs today’s strength habit once; a repeat does not. This is not voice.
3. Chunked type 8 in `mark-dev`. Test: a clip larger than `MAX_BODY_LENGTH` either arrives whole or the watch shows that it did not send.

**Risks.** The registry dies with the Gadgetbridge process. #7561 is unchanged.

## 2. Optional speech-to-text hook (mark-dev)

**Feasibility: a buffer can be transcribed, and an unsupported engine opens the microphone. This tree has no SpeechRecognizer call.**

`RecognizerIntent.EXTRA_AUDIO_SOURCE` ([RecognizerIntent](https://developer.android.com/reference/android/speech/RecognizerIntent#EXTRA_AUDIO_SOURCE)) is a `ParcelFileDescriptor` the caller already opened. It replaced `EXTRA_AUDIO_INJECT_SOURCE` in API 33. Also send channel count, `ENCODING_PCM_16BIT`, and sample rate 16000. Set `EXTRA_SEGMENTED_SESSION` to `EXTRA_AUDIO_SOURCE` so the session ends when the pipe closes.

That page says a recognizer which does not support the extra opens the mic. Nothing in the manifest advertises support. Call `checkRecognitionSupport` (API 33) before `startListening`, and still prove on device that the mic stayed closed. `SpeechRecognizer` requires `RECORD_AUDIO` even for a pipe ([SpeechRecognizer](https://developer.android.com/reference/android/speech/SpeechRecognizer)). Gadgetbridge’s minSdk is 24; the Pixel is above 33. Use `createOnDeviceSpeechRecognizer` only when `isOnDeviceRecognitionAvailable` is true. Do not call `createSpeechRecognizer()` with no component. The user picks an installed on-device service (FUTO Voice Input or another Whisper `RecognitionService`). No model is bundled.

Flow audio is already PCM. `ZeppOsAssistantService.handleVoiceData` decodes Opus with Concentus and `handleEnd` drops the buffer after the speaker. Keep that PCM and run this hook. `sendReply(String)` shows the transcript on the watch. Do not play the clip back through the speaker once the hook is on.

**Architecture.** One helper takes PCM16 mono 16 kHz from type 8 (after Concentus, for codec 2), from Flow, or from a `voice_memos` file. It writes a pipe and, only after the support check, calls `startListening`. Results broadcast `nodomain.freeyourgadget.gadgetbridge.action.WATCH_APP_VOICE_TEXT` with `setPackage`, extras `device`, `appId`, `text`. Same watch-app opt-in. A second opt-in, off by default, also sends `WATCH_APP_VOICE_RECORDING`. If no on-device engine is installed, the support check fails, or API is below 33, do not start the recognizer. Send the raw-audio broadcast anyway so LIFE Whisper can run. When text was produced, raw audio goes out only if that opt-in is on. Text is a short string, so the binder cap does not apply to it. Upstream can take the helper without LIFE.

**Milestones.**

1. Pipe a PCM fixture into `checkRecognitionSupport` and do not call `startListening` when the result is unsupported. Test: unsupported engine, zero calls, and a raw-audio broadcast is still built.
2. On a supported engine, `onResults` becomes `WATCH_APP_VOICE_TEXT`. Test: a known PCM phrase yields that text; the raw broadcast is absent unless the opt-in is on; Flow’s buffer is passed in and `sendReply` gets the same text.
3. Device gate, recorded in the checklist below. If the installed engine opens the mic, disable the hook for that engine and leave the raw-audio path on.

**Risks.** FUTO may ignore `EXTRA_AUDIO_SOURCE`. A false “supported” that opens the mic would transcribe the room. `RECORD_AUDIO` is requested only with the hook. LIFE Whisper remains the fallback.

## 3. LIFE on the phone

**Feasibility: check-ins, streaks, and want reminders exist. The companion receiver does not.** `HabitStreaks.toggleToday` is the check-in. `cat_read` and `cat_strength` are in `HabitCatalog.kt`. No-smoking is not. Open Wants already alarm at 20:00 the day before and 08:00 morning-of (`WantScheduler.kt`). `PatternNeedle` is offline in English and Serbian. Whisper returns null under 32000 bytes.

**Architecture.** No planner table. Morning and evening are one notification and a review sheet over `todayRow` and open Wants. “10–20 pages” is the gray why on reading. A focus timer writes a `focus` note. One 21:00 alarm only if something is still open. On `WATCH_APP_VOICE_TEXT`, store the memo and send that text back. With raw audio and no text, run Whisper, then send the same reply.

**Milestones.**

1. Check-ins. Add a no-smoking catalog row. Test: `HabitCatalogRegressionTest` still passes (unique ids, every row editable, no Evening hygiene). Toggle on, then off, removes today’s log. An empty today still counts from yesterday (`HabitStreakTest`).
2. Glance and review. 08:00 lists open today habits and open Wants. 21:00 only if something is open. Review sheet saves one note tagged `review`. Test: an open habit schedules one 21:00 alarm; a clear day schedules none.
3. Companion ops and transcript reply. Test: two toggles with one `clientId` write one log; a text broadcast stores one memo and the outgoing type-4 body contains that text; with no text broadcast, a PCM fixture uses Whisper when installed and returns `stt: "off"` when it is not. `./build.sh test`.

## 4. Mini app (appId 28480, name Life)

**Feasibility: screens can be built, and Connected is a zml round trip.** Target `432x514-amazfit-bip-max`, design width 432 ([device list](https://docs.zepp.com/docs/reference/related-resources/device-list/)). Pin `@zeppos/zml` at 0.0.38. Vibrator is API 2.0 ([Vibrator](https://docs.zepp.com/docs/reference/device-app-api/newAPI/sensor/Vibrator/)). Offline queue in LocalStorage, permission `device:os.local_storage` ([LocalStorage](https://docs.zepp.com/docs/reference/device-app-api/newAPI/storage/localStorage/)). Keyboard is API 4.2 ([keyboard](https://docs.zepp.com/docs/reference/device-app-api/newAPI/ui/keyboard/)); below that, chips. Record to `data://` ([Recorder](https://docs.zepp.com/docs/reference/device-app-api/newAPI/media/Recorder/)), then type 8 codec 2. The app is not in this repo yet.

**Architecture.** Offline until `ping` returns. Draw the last `today` from LocalStorage. Each tap appends `{clientId, op}` and requests it; on failure it stays queued. Refresh flushes, then replaces the cache. Hold-to-talk stops at 10 seconds until section 1 milestone 3 (PCM 16 kHz 16-bit mono is 32000 bytes/s, so 15 seconds does not fit one frame). Show the transcript from the type-4 reply.

**Milestones.**

1. Land the app under `watch/`. Test: `zeus build` for `432x514-amazfit-bip-max` with zml 0.0.38. Lock a captured `ping` before any other op.
2. Today list, text memo, offline queue. Test: opt-in off stays Offline and queues; opt-in on, two taps, LIFE shows one toggle.
3. Timer and voice. 25-minute timer, one vibration, queue `focus 25`. One type-8 frame until chunking exists. Test: drop BLE during the timer; it still finishes; after reconnect the memo and the transcript are in LIFE once each.

## On-device checklist (Bip Max)

Run on the Pixel with markdev, airplane mode on, opt-in on for this watch only.

- `ping` shows Connected. After force-stop, Connected returns only once LIFE binds again.
- Two habit taps make one LIFE log. A memo queued with the radio off appears once after reconnect.
- Canned “Gym” and a keyboard reply each log once. The Flow screen does not send a notification reply.
- With no recognizer, a short recording becomes a Whisper memo and the watch shows that text.
- With FUTO or another offline engine, the log shows a pipe, not a mic capture, and `WATCH_APP_VOICE_TEXT` matches the phrase. Raw audio appears only after that opt-in.
- Flow shows `sendReply` text and does not drop the PCM. Note whether `voice_memos` is present; if not, leave `0x0033` unused.
- After chunking, a clip past 10 seconds transcribes once, and a failed oversize shows on the watch.

## Order

1. Reading, gym, and no-smoking check-ins, then the evening review (section 3, milestones 1–2).
2. LIFE companion receiver, `ping`, today, toggle, text memo, offline queue (section 1 milestone 1, section 3 milestone 3, section 4 milestones 1–2).
3. Speech hook: pipe, `WATCH_APP_VOICE_TEXT`, Flow PCM kept, transcript back on the watch; Whisper when no engine qualifies (section 2, section 3 milestone 3).
4. `RemoteInput` and canned lines for LIFE notifications (section 1 milestone 2). Notification voice stays blocked (#7561).
5. Chunked type 8, raw-audio opt-in, and the `voice_memos` check on the Bip Max (section 1 milestone 3, checklist). Then raise the 10-second cap.
