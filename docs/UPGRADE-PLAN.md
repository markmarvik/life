# Upgrade plan

Owner: Mark, Belgrade. Pixel 8 Pro on GrapheneOS. Amazfit Bip Max: microphone, speaker, rotor motor, 432×514, design width 432, deviceSource `11206915`. Mini app API floor 4.0. Gadgetbridge package `nodomain.freeyourgadget.gadgetbridge.markdev`, repo `github.com/markmarvik/gadgetbridge-dev` branch `mark-dev` at `2714f84a6a`, including [PR #7290](https://codeberg.org/Freeyourgadget/Gadgetbridge/pulls/7290) and voice frame `9cd71ea440` (untested on a device). LIFE `modernise` at `234c1f7` has no companion receiver. That commit’s `applicationId` default is `nodomain.freeyourgadget.gadgetbridge`; LIFE still addresses the markdev package.

## Constraints

`AGENTS.md` forbids wearables, a planner, due lists, Deep Work, and streaks as scores. Keep today’s row and consecutive-day streaks (`HabitStreaks.kt`, `TodayHabitRow.kt`). The companion change allows a BIP Max that only logs and reminds through Gadgetbridge. No health metrics, Zepp cloud, or network speech-to-text. Transcribe with `CactusNeedle.transcribe` (Whisper tiny, local).

Do not add loopback HTTP. LIFE is the companion `mark-dev` already delivers to. Tests call the handler the receiver calls.

## 1. Companion channel and notification replies

**Feasibility: text and one voice frame already reach a companion. A spoken notification reply does not. There is no chunking.**

`ZeppOsAppsService.handleJsPayload` reads apps endpoint `0x00a0`. `TYPE_OPEN` (1) is acked inside Gadgetbridge, which stores the watch port. `TYPE_MESSAGE` (4) is base64’d and broadcast only when device pref `third_party_apps_watch_app_messages` is on (`devicesettings_watch_app_messages_third_party_apps.xml`) and `WatchAppCompanionRegistry` has a package for that MAC and decimal app id. Otherwise it logs “No companion” and drops the bytes. Action `nodomain.freeyourgadget.gadgetbridge.action.WATCH_APP_MESSAGE`, `setPackage` to the companion (`WatchAppMessageIntents.incoming`). Extras: `device` (MAC), `appId`, `payload` (canonical base64; `YQ` without padding is rejected by `ZeppOsJsMessage.decodePayload`).

LIFE binds and replies with an explicit broadcast, `setPackage` to the markdev id, action `nodomain.freeyourgadget.gadgetbridge.command.SEND_WATCH_APP_MESSAGE`. Extras: `device`, `appId` (`28480`; leading zeros are stripped), `payload` (canonical base64 of the reply), `replyTo` (a `PendingIntent` whose creator is `com.life.app`). `IntentApiReceiver` binds `reply.getCreatorPackage()` even with no payload, and ignores the command when the opt-in is off. The registry is in memory and is cleared when the device is removed. Gadgetbridge base64-decodes `payload` and writes a type-4 frame (`sendWatchAppMessage`). The watch must speak first; a phone message does not open zml ([zml API](https://zepp-health.github.io/zml/api)).

Voice is one frame, `TYPE_VOICE_RECORDING` (8), from `9cd71ea440`. Ten-byte header: sampleRate u32 big-endian, bitDepth u16 little-endian, channels u8, unused u8, codec u8 (0 PCM, 1 MP3, 2 OPUS), then raw audio (`ZeppOsJsMessage`). Gadgetbridge strips the header and broadcasts `nodomain.freeyourgadget.gadgetbridge.action.WATCH_APP_VOICE_RECORDING` with extras `device`, `appId`, `payload` (base64 of the audio only), `sampleRate`, `bitDepth`, `channels`, `codec`. Same opt-in. No second frame. `MAX_BODY_LENGTH` is 393216, so audio past 393206 bytes is logged and dropped, and the watch is not told.

Notification replies stay text. `ZeppOsNotificationService` `NOTIFICATION_CMD_REPLY` (`0x04`) emits `GBDeviceEventNotificationControl.Event.REPLY` only when the phone notification had a reply action. `WantNotifications.show` sets no `RemoteInput`. Flow on `0x004a` still plays Opus on the phone speaker. Voice on the notification screen is a different session and is blocked ([#7561](https://codeberg.org/Freeyourgadget/Gadgetbridge/issues/7561)). Canned lines stay `ZeppOsCannedMessagesService` endpoint `0x0013`, 16 slots, 140 UTF-8 bytes. Type 8 does not answer a notification.

**Architecture.** LIFE exports a receiver for the two watch actions. On each process start it sends `replyTo` for app `28480`. Message bodies are the zml payload. LIFE answers `ping`, keeping `traceId`, `spanId`, and `seqId` when the body is `hmrpcv1` (the shape [#7385](https://codeberg.org/Freeyourgadget/Gadgetbridge/issues/7385) captured), plus `today`, `toggle`, `memo`, and `queue`. The reply extra is base64 of that JSON. Voice is decoded to 16 kHz mono PCM16 for Whisper. The transcript returns as a type-4 message.

**API.** No HTTP. `ping` → `{ok, stt}`. `today` → `{date, habits:[{id, name, done, streak}], wants:[{id, title, due}]}`. `toggle` `{id, clientId}` → `{done, streak}`. `memo` and `queue` `{items:[{clientId, op, id, text}]}` → `{eventId}`. `clientId` is idempotent in a side file. `docs/EXPORT.md` stays schema 1. Accept codec 0 or 2 only. The watch stops at 10 seconds: PCM 16 kHz 16-bit mono is 32000 bytes/s, so 15 seconds does not fit one frame. Recorder Opus does fit; the file is not standard Ogg ([Recorder](https://docs.zepp.com/docs/reference/device-app-api/newAPI/media/Recorder/)).

**Milestones.**

1. Bind and ping. Settings “Watch companion” sends `replyTo`. Test: opt-in on, a `ping` reaches `com.life.app` and the base64 reply is a type-4 frame; opt-in off, nothing is delivered; a new `replyTo` after a simulated process death binds again.
2. Notification text, separate from the mini app. Add `RemoteInput` and five canned lines (Done, Read, Gym, No smoking, Later). Test: reply `gym` logs today’s strength habit once; a repeat does not. This is not voice.
3. Chunking in `mark-dev`. Split type 8 and reassemble before the broadcast, or reject oversize on the watch with a visible failure. Test: a buffer larger than `MAX_BODY_LENGTH` either arrives whole or the watch shows that it did not send. Until then the mini app stops at 10 seconds.

**Risks.** Voice is untested on hardware. Connected means a live `ping`; the registry dies with the Gadgetbridge process. #7561 is unchanged.

**Effort.** 1 is a receiver and a bind. 2 is a notification action. 3 is a frame loop in `ZeppOsJsMessage`.

## 2. LIFE on the phone

**Feasibility: check-ins, streaks, and want reminders exist. The companion does not.** `HabitStreaks.toggleToday` is the check-in. `cat_read` and `cat_strength` are in `HabitCatalog.kt`. No-smoking is not. Open Wants already alarm at 20:00 the day before and 08:00 morning-of (`WantScheduler.kt`). `PatternNeedle` is offline in English and Serbian. Whisper returns null under 32000 bytes.

**Architecture.** No planner table. The morning list and the evening review are a notification and one sheet over `todayRow` and `WantDomain.upcoming`. “10–20 pages” is the gray why on reading. The focus timer writes a note tagged `focus`. One 21:00 alarm, only if a today habit or a Want is open.

**API.** Section 1. `memo` text goes through `PatternNeedle` when it names a habit, otherwise `logNote`.

**Milestones.**

1. Check-ins. Add a no-smoking catalog row (name, icon, gray why). Use Read before bed, Strength training, and No smoking. Test: `HabitCatalogRegressionTest` still passes (unique ids, every row editable, no Evening hygiene). Toggle on, then off, removes today’s log. An empty today still counts from yesterday (`HabitStreakTest`).
2. Glance and review. 08:00 lists open today habits and open Wants. 21:00 only if something is open. Review sheet saves one note tagged `review`. Test: an open habit schedules one 21:00 alarm; a clear day schedules none; the note is tagged; timeline order is unchanged.
3. Companion ops `today`, `toggle`, `memo`, `queue`. Test: two toggles with one `clientId` write one log; `memo` writes one note; `./build.sh test`.
4. Voice. A type-8 PCM fixture transcribes when Whisper is installed and returns `stt: "off"` when it is not. An Opus fixture unwraps to PCM and uses the same path. Two seconds of silence is rejected. The timer adds one focus note.

**Risks.** If Whisper tiny mangles Serbian, put Vosk behind the same PCM buffer, still one local download from Settings.

**Effort.** 1–2 are habits and alarms. 3 is the receiver tests. 4 is a decoder in front of Whisper.

## 3. Mini app (appId 28480, name Life)

**Feasibility: screens can be built, and Connected is a zml round trip.** Target `432x514-amazfit-bip-max`, design width 432, deviceSource `11206915` ([device list](https://docs.zepp.com/docs/reference/related-resources/device-list/)). Pin `@zeppos/zml` at 0.0.38 and `request` JSON ([zml](https://zepp-health.github.io/zml/api)). The watch opens the session. Vibrator is API 2.0 ([Vibrator](https://docs.zepp.com/docs/reference/device-app-api/newAPI/sensor/Vibrator/)). Queue in LocalStorage, API 3.0, permission `device:os.local_storage` ([LocalStorage](https://docs.zepp.com/docs/reference/device-app-api/newAPI/storage/localStorage/)). Keyboard is API 4.2 ([keyboard](https://docs.zepp.com/docs/reference/device-app-api/newAPI/ui/keyboard/)); below that, show chips. Record with the Recorder to `data://`, then one type-8 frame, codec 2. The app is not in this repo yet.

**Architecture.** Offline until `ping` returns. Draw the last `today` from LocalStorage. Each tap appends `{clientId, op}` and requests it; on failure it stays queued. Refresh flushes, then replaces the cache. Hold-to-talk stops at 10 seconds until section 1 milestone 3. The transcript comes back as a message.

**API.** Section 1. The watch creates `clientId`.

**Milestones.**

1. Land the app under `watch/` (Offline or Connected, five events, three memos, Refresh). Test: `zeus build` for `432x514-amazfit-bip-max` with zml 0.0.38; a fake of the JSON ops shows five rows.
2. Today list and text memo. Tap toggles, queue, Refresh, keyboard or three chips. Test: opt-in off stays Offline and queues; opt-in on, two taps, LIFE shows one toggle; Refresh matches `today`.
3. Timer and voice. 25-minute timer, one vibration, queue `focus 25`. One type-8 frame, codec 2, at most 10 seconds. Test: drop BLE during the timer; it still finishes and vibrates; after reconnect the memo and the transcript are in LIFE once each; an 11th second does not start another frame.

**Risks.** zml 0.0.38 may wrap JSON in a binary envelope. Milestone 1 locks a captured `ping` before any other op. A 4.0 image has no keyboard API.

**Effort.** Watch UI, a queue, and one recorder send. Chunking stays in Gadgetbridge.

## Order

1. Reading, gym, and no-smoking check-ins, then the evening review note (section 2, milestones 1–2).
2. LIFE binds as the companion and a `ping` shows Connected (section 1, milestone 1).
3. Today, toggle, text memo, and the offline queue (section 2 milestone 3, section 3 milestones 1–2).
4. Type-8 recording, 10-second cap, Whisper, transcript on the watch (section 2 milestone 4, section 3 milestone 3). Notification voice stays blocked (#7561); canned text is the reply fallback (section 1, milestone 2).
5. Chunking, or a visible oversize failure, in `mark-dev` (section 1, milestone 3). Then raise the cap.
