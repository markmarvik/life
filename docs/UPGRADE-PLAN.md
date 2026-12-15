# Upgrade plan

Owner: Mark, Belgrade. Pixel 8 Pro on GrapheneOS. Amazfit Bip Max: microphone, speaker, rotor motor, 432×514, design width 432, deviceSource `11206915`, two keys. Latest published API_LEVEL is 4.4 (Zepp OS 5.0); build the mini app with a 4.0 floor. Paired only through Gadgetbridge (fork `codeberg.org/markmarvik/Gadgetbridge` at `86703c8`; upstream `Freeyourgadget/Gadgetbridge`). LIFE `modernise` at `234c1f7` has no `WatchBridge.kt` and no watch app.

## Constraints

`AGENTS.md` forbids wearables, a planner, due lists, Deep Work, and streaks as scores. Keep today’s row and consecutive-day streaks (`HabitStreaks.kt`, `TodayHabitRow.kt`). The bridge edit allows a BIP Max companion that only logs and reminds through Gadgetbridge. No health metrics, Zepp cloud, or network speech-to-text. Transcribe with `CactusNeedle.transcribe` (Whisper tiny, local). GrapheneOS has no Google speech recognizer.

## 1. Gadgetbridge voice

**Feasibility: reply text works; microphone PCM is decoded and discarded; a spoken notification reply does not work.**

The recorder (API_LEVEL 3.0) writes Opus under `data://` ([Recorder](https://docs.zepp.com/docs/reference/device-app-api/newAPI/media/Recorder/)). The file is not standard Ogg (8-byte header, then packets).

Reply text: `ZeppOsNotificationService.java` `NOTIFICATION_CMD_REPLY` (`0x04`) reads a C string and emits `GBDeviceEventNotificationControl.Event.REPLY`. The watch shows a reply action only when the phone notification has one (`hasReply`). `WantNotifications.show` sets no `RemoteInput`, so a watch reply has nowhere to go.

Canned lines: `ZeppOsCannedMessagesService.java` endpoint `0x0013`, from `ZeppOsSupport.onSetCannedMessages`. Sixteen generic strings, 140 UTF-8 bytes each.

Flow audio: `ZeppOsAssistantService.java` on `0x0011` (Alexa) and `0x004a` (`ENDPOINT_ZEPP_FLOW`). `CMD_VOICE_DATA` (`0x05`) is Opus, Concentus-decoded to 16 kHz mono PCM, then played on an `AudioTrack`. `handleEnd` stops there. `DUMP_RAW_VOICE` is false. Upstream describes forwarding ([#7233](https://codeberg.org/Freeyourgadget/Gadgetbridge/pulls/7233), [#7559](https://codeberg.org/Freeyourgadget/Gadgetbridge/issues/7559), [#6071](https://codeberg.org/Freeyourgadget/Gadgetbridge/issues/6071)). This tree does not. Voice on the notification screen is a different session and is blocked ([#7561](https://codeberg.org/Freeyourgadget/Gadgetbridge/issues/7561)): Flow will not send that reply, and simple text `0x09` is ignored there.

System memos: `ZeppOsVoiceMemosService.java` endpoint `0x0033` lists `.opus` and downloads over BLE. `ZeppOsCoordinator.supportsAudioRecordings` requires display item `voice_memos`. Unconfirmed on this Bip Max until that flag is read.

Watch HTTP cannot call LIFE. `ZeppOsHttpService.java` allows GET only, and only weather plus `api-mifit.huami.com`. Every POST is “no internet”.

Mini-app BLE is not hosted. `ZeppOsAppsService.handleJsPayload` logs that JS payloads are unimplemented. `@zeppos/zml` expects a side service in the Zepp app ([intro](https://docs.zepp.com/docs/v2/guides/framework/side-service/intro/)). A newer Gadgetbridge receives the bytes and still drops them ([#7385](https://codeberg.org/Freeyourgadget/Gadgetbridge/issues/7385)).

**Architecture.** Path A (first): keyboard or a canned line → `0x1e` reply → LIFE `RemoteInput` → `PatternNeedle`. Path B: Flow → the PCM Gadgetbridge already decoded → `POST /api/voice/audio` → Whisper → `sendReply(String)` on the watch. Cap 15 seconds. Path C, only with `voice_memos`: same route for a downloaded `.opus`. Until #7561 has a reply format, a notification is answered with canned lines (Done, Read, Gym, No smoking, Later) or the watch keyboard.

**API.** `POST /api/voice/audio`. Raw body, max 512 KiB. Headers `X-Life-Codec` (`pcm16le` or `opus`), `X-Life-Rate: 16000`, `X-Life-Kind: memo`, `X-Life-Client-Id`. Response `{text, eventId}`. Reject under one second of PCM (`CactusNeedle.transcribe` already returns null below 32000 bytes). `POST /api/voice/memo` stays `{text}` for Path A.

**Milestones.**

1. Text reply. Answerable LIFE notifications get a `RemoteInput`. The receiver runs `PatternNeedle` or `logNote`. Write the five canned lines. Test: watch reply `gym` logs today’s strength habit once; `note buy milk` creates one note; a repeat does not duplicate. Airplane mode stays on.
2. Flow audio. Buffer PCM in `handleVoiceData`; POST on session end or at 15 seconds; `sendReply` with the transcript. Test: one short English phrase and one short Serbian phrase each become one note, the watch shows the text, and nothing leaves the phone.
3. Memo pull, only if the Bip Max reports `voice_memos`. Test: a system memo appears in Gadgetbridge recordings and as one LIFE transcript.

**Risks.** Assistant version other than 3 or 5 returns early in `handleCapabilitiesResponse`. Frame length is 1 byte or 4-plus-4 by version. Re-read `handleJsPayload` on the installed nightly before editing it.

**Effort.** 1 is a notification action plus canned messages. 2 is one Gadgetbridge service plus the audio route. 3 wires a download that already exists.

## 2. LIFE on the phone

**Feasibility: check-ins, streaks, and want reminders exist. The bridge does not.** `HabitStreaks.toggleToday` is the check-in. `cat_read` and `cat_strength` are in `HabitCatalog.kt`. No-smoking is not. Open Wants already alarm at 20:00 the evening before and 08:00 the morning of (`WantScheduler.kt`). `PatternNeedle` dispatches offline in English and Serbian.

**Architecture.** No planner table. Morning glance and evening review are one notification and one sheet over `todayRow` and `WantDomain.upcoming`. “10–20 pages” is the gray why on reading. Streaks stay consecutive days. The focus timer calls `logNote` with tag `focus` and the minutes in the body. One extra alarm at 21:00 local, only if a today habit or a Want is open, using the `WantScheduler` alarm pattern.

**API.** New `app/src/main/java/com/life/app/watch/WatchBridge.kt`, bind `127.0.0.1:47823` only, foreground service, off unless Settings “Watch bridge” is on.

- `GET /api/health` → `{ok, stt: "whisper"|"off", zone}`
- `GET /api/timeline?limit=5` → `{events:[{id, kind, title, at}]}`
- `GET /api/voice/memos?limit=3` → `{memos:[{id, text, at}]}`
- `GET /api/today` → `{date, habits:[{id, name, done, streak}], wants:[{id, title, due}]}`
- `POST /api/log` `{text}` → `{eventId, kind}` via PatternNeedle
- `POST /api/voice/memo` `{text, clientId}` → `{eventId}`
- `POST /api/habits/{id}/toggle` → `{done, streak}`
- `POST /api/queue` `{items:[{clientId, op, id, text}]}`
- `POST /api/voice/audio` as in section 1

Idempotency keys live in a side file. `docs/EXPORT.md` stays schema 1. Refuse a non-loopback peer.

**Milestones.**

1. Check-ins. Add a no-smoking catalog row (name, icon, gray why). Use Read before bed, Strength training, and No smoking. Test: `HabitCatalogRegressionTest` still passes (unique ids, every row editable, no Evening hygiene). Toggle on, then off, removes today’s log. An empty today still counts the streak from yesterday (`HabitStreakTest`).
2. Glance and review. 08:00 lists open today habits and open Wants. 21:00 only if something is open. Review sheet saves one note tagged `review`. Test: an open habit schedules one 21:00 alarm; a clear day schedules none; the note is tagged; timeline order is unchanged.
3. Bridge, text only. Test: `127.0.0.1` can read today and post a toggle; a non-loopback bind fails; the same `clientId` writes one event; `./build.sh test`.
4. Audio route and timer. Test: two seconds of silence is rejected; a checked-in PCM fixture transcribes when Whisper is installed and returns `stt: "off"` when it is not; the timer adds one focus note.

**Risks.** On GrapheneOS the user must allow the bridge notification and leave LIFE unrestricted. If Whisper tiny mangles Serbian, put Vosk behind the same PCM route, still one local download from Settings.

**Effort.** 1 and 2 are habits, alarms, and one sheet. 3 is the service and its tests. 4 is thin once the service exists.

## 3. Mini app (appId 28480, name Life)

**Feasibility: the screens can be built; Connected cannot, on this Gadgetbridge.** Target `432x514-amazfit-bip-max`, design width 432, deviceSource `11206915` ([device list](https://docs.zepp.com/docs/reference/related-resources/device-list/)). Pin `@zeppos/zml` at 0.0.38. Vibrator is API 2.0, including notification and timer scenes ([Vibrator](https://docs.zepp.com/docs/reference/device-app-api/newAPI/sensor/Vibrator/)). Queue with LocalStorage, API 3.0, permission `device:os.local_storage` ([LocalStorage](https://docs.zepp.com/docs/reference/device-app-api/newAPI/storage/localStorage/)). Keyboard is API 4.2 ([keyboard](https://docs.zepp.com/docs/reference/device-app-api/newAPI/ui/keyboard/)); below that, show chips. The app is not in this repo. A recorder file still needs the zml transfer #7385 shows is unanswered.

**Architecture.** Draw the last `GET /api/today` from LocalStorage. Each tap appends `{clientId, op}` and tries zml once. On failure the row stays queued and the status stays Offline. Refresh flushes, then replaces the cache. Phone nudges stay LIFE notifications. The on-watch timer vibrates on its own. Hide the recorder until a file round-trip works for appId 28480. Until then a memo is a chip, the keyboard, or Path B.

**API.** Section 2 only. The watch creates `clientId`.

**Milestones.**

1. Land the current app under `watch/` (Connected or Offline, five events, three memos, Refresh) against a desktop fake of the HTTP API. Test: `zeus build` for `432x514-amazfit-bip-max` with zml 0.0.38; the offline fixture shows five rows.
2. Today list. Tap toggles, queue, Refresh. Test: phone radio off, two taps, then reconnect; LIFE shows one toggle; Refresh matches `GET /api/today`.
3. Text memo and timer. Keyboard or three chips; 25-minute timer; one vibration at the end; queue `focus 25`. Test: drop BLE during the timer; it still finishes and vibrates; the memo is in LIFE after the next refresh.
4. Recorder, only after the fork answers zml file transfer for appId 28480. Test: a five-second clip becomes one memo; the audio is not committed; the transcript matches Path B on the same phrase.

**Risks.** zeus may need the Zepp app once to install. Do not reuse a 480-wide round layout. A 4.0 image has no keyboard API. Do not ship a recorder button without a text fallback.

**Effort.** 1–3 are the watch UI plus a queue. 4 waits on the fork.

## Order

1. Reading, gym, and no-smoking check-ins, then the evening review note (section 2, milestones 1–2).
2. Notification reply and canned lines into PatternNeedle (section 1, milestone 1).
3. Loopback bridge: today, toggle, memo, queue (section 2, milestone 3).
4. Flow PCM to Whisper, transcript on the watch (section 1 milestone 2 and section 2 milestone 4). Spoken notification replies stay canned text or the keyboard.
5. Mini app today list, offline queue, and timer vibration (section 3, milestones 1–3). Connected and the recorder wait on a Gadgetbridge side-service companion.
