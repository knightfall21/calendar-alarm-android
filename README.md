# Calendar Alarm

An Android alarm clock whose alarms are set from a Google Calendar. Add, move, or delete an
event in the calendar you choose and the alarm follows: the event's start time is the alarm
time, and its title is the alarm label.

## How it works

The app reads the phone's own synced copy of the calendar (the Android Calendar Provider), so
there is no Google sign-in, no server, and it works offline. Google Calendar's normal sync
brings changes made on other devices to the phone.

It keeps exactly **one** system alarm armed: the next event in the chosen calendar (or a pending
snooze, if that is sooner). Every sync recomputes that from scratch and replaces whatever was
armed, so moved and deleted events need no special handling. The alarm is armed with
`AlarmManager.setAlarmClock()`, the same mechanism the stock Clock uses: exact, not delayed by
Doze, and shown as the alarm icon in the status bar.

A sync runs when:

- the phone's calendar data changes (a `JobScheduler` content-trigger job),
- the phone restarts, the app is updated, or the clock or time zone changes,
- every 6 hours, as a safety net,
- the app is opened, and after each alarm rings, is dismissed, or is snoozed.

Each sync also saves the alarms that follow the next one (up to 50). After a restart, Android
keeps the calendar locked away until the phone is unlocked for the first time, so the app
re-arms straight away from that saved plan instead, and does a full calendar read once the phone
is unlocked. A phone that restarts overnight and stays locked still rings in the morning, and
keeps ringing each planned alarm in turn.

Which events count:

- timed events only; all-day events are ignored,
- cancelled events and events you declined are ignored,
- recurring events ring on every occurrence,
- events starting in the same minute ring once and show both titles,
- only the next 14 days are considered.

The main screen lists the alarms as cards: label, time, and a row of day circles (S M T W T
F S). A weekly or daily repeating event appears once, with its repeat days filled in and
summarised as "Monday", "Weekdays", "Every day" and so on. A one-time event shows "Today",
"Tomorrow" or its date, with no days filled in. Monthly and yearly events are shown as one-time
cards for each occurrence in the next 14 days. The cards only display alarms; to change an
alarm, edit the event in the calendar.

When an alarm fires it plays its sound (the alarm tone, which also vibrates, or a YouTube Music
playlist, see below) and shows a full-screen alarm over the lock screen with **Snooze** (10
minutes) and **Dismiss**. A playlist plays until you dismiss or snooze the alarm. An unanswered
alarm tone stops after 10 minutes and leaves a "Missed alarm" notification.

## Alarm sound

An alarm plays the phone's alarm tone, or a playlist from YouTube Music. The playlist plays in
order, not shuffled, and as an alarm: on the alarm volume, and through the phone's speaker even
with earbuds connected. It plays until you dismiss or snooze the alarm, however long that takes;
unlike the alarm tone, it does not give up after 10 minutes.

The alarm tone vibrates as it rings; a playlist does not. A playlist alarm is therefore silent for
the few seconds YouTube Music takes to start.

Playlists need YouTube Music patched with Morphe, with two of its patches:

- **Android Auto third-party apps**, which lets other apps browse YouTube Music's library, and
- **Alarm app playback**, which tells the app each playlist's ID and plays a playlist as an alarm.

The app looks for Morphe's package, `app.morphe.android.apps.youtube.music`, first, then the
original `com.google.android.apps.youtube.music`, which root installs keep. It talks to YouTube
Music the way Android Auto does, through its media browser service, so it needs no sign-in or
permission of its own.

**The default playlist.** Under **Alarm sound** on the main screen, tap **Choose** and pick a
playlist from your YouTube Music library, or **Alarm tone**. Alarms play it unless their event
names another playlist. **Test alarm in 10 seconds** plays it too.

A playlist that is not in your YouTube Music library, such as one made on YouTube under another
account, can be the default too: tap **Use a link…** and paste its link. These links work:
`youtube.com/playlist?list=…`, `music.youtube.com/playlist?list=…`, a video link with
`&list=…` in it, and a `youtu.be` link with `?list=…`. A playlist ID on its own works too. If
the library cannot be listed (for example, YouTube Music does not answer), the message about it
offers **Use a link…** as well. A playlist chosen this way shows as "Playlist from link", or
under its library name if it is in the library after all.

**A playlist for one event.** Add a line like this to the event's description:

```
Playlist: Morning Mix
```

The first line that starts with `Playlist:` counts, in any capitalisation. Formatting that Google
Calendar adds when the description is written on the web (bold, links, bullet lists) does not
matter. After `Playlist:` write one of:

- the playlist's **name**, as it appears in your YouTube Music library; capitalisation does not
  matter,
- a **link** to it from YouTube Music or YouTube, such as
  `https://music.youtube.com/playlist?list=PL…`, whose `list=` part is what counts, or
- its **ID**: `PL…`, `OLAK5uy_…` (an album), `RDCLAK…`, or `LM` for Liked music. A leading `VL`,
  as in YouTube Music's browse IDs, is ignored. For any other kind of ID, use a link.

The alarm's card shows the playlist as "♪ Morning Mix". Events that start in the same minute ring
once and play the first playlist any of them names. A snoozed alarm plays the same playlist again.

**When a playlist cannot play, the alarm still rings.** The alarm tone plays instead, and vibrates,
when:

- the phone has restarted and has not been unlocked since: YouTube Music cannot run until then,
- YouTube Music is not installed,
- YouTube Music is not playing within about 20 seconds of the alarm going off,
- while the alarm rings, YouTube Music stops, reports an error, stays paused or buffering for 20
  seconds, or its connection drops.

Like any alarm tone, it then stops 10 minutes after it starts if the alarm is not answered.

A playlist name that is not in the library plays the default playlist instead, or the alarm tone
if no default is chosen.

The playlist stays on the alarm stream for as long as the alarm rings because the app hands
YouTube Music a token with its request. If the app is closed without stopping the playlist (it
crashes or is force stopped), YouTube Music notices that the token is gone, and what it starts
playing after that plays as media again. With a build of the **Alarm app playback** patch from
before playlists played until the alarm is answered, the playlist moves off the alarm stream after
15 minutes; patch YouTube Music again to fix that.

As a safety net, if YouTube Music is playing but nothing plays as an alarm (the patch did not take
effect, or stopped taking effect), the app raises the media volume to the same level as the alarm
volume while the alarm rings, and puts it back afterwards. It checks again every minute while the
playlist plays. Dismissing or snoozing stops YouTube Music, and so does the alarm tone taking
over.

## Setup

1. In Google Calendar, create a calendar just for alarms (for example "Alarms") and make sure
   it is set to sync on the phone (Google Calendar app > Settings > the calendar > Sync).
2. Install the app, open it, and tap **Allow** on each row under Permissions.
3. Tap **Choose calendar** and pick the alarms calendar.
4. Optionally, under **Alarm sound**, tap **Choose** and pick a YouTube Music playlist.
5. Tap **Test alarm in 10 seconds** and lock the screen to check sound and the alarm screen.

## Building

Open the project in Android Studio, or from the command line with a phone connected over USB:

```bash
./gradlew testDebugUnitTest
```

```bash
./gradlew installDebug
```

Requires the Android SDK; `local.properties` with your `sdk.dir` is generated locally and is not
checked in. Min SDK 26, target/compile SDK 35.

## Limitations

- A change made on another device only takes effect once Google Calendar has synced it to the
  phone, usually within seconds to a few minutes, but longer with no connection or with battery
  saver restricting sync.
- Between a restart and the first unlock, alarms come from the plan saved at the last sync.
  Calendar changes that had not reached the app by then take effect after the unlock.
- To make that possible, the times, titles and `Playlist:` lines of the upcoming alarms are kept
  in Android's device-protected storage, which is readable before the screen lock is entered, as
  the stock Clock's alarms are, and so is the default playlist's name. Nothing else from the
  calendar is stored.
- A playlist alarm depends on YouTube Music fetching the playlist. With no connection, or if
  YouTube Music is signed out or updated in a way the patches no longer fit, the alarm tone rings
  instead, up to about 20 seconds late.
- An event that starts while the phone is switched off is skipped, not rung late.
- Some phone makers (Xiaomi, Huawei, some Samsung settings) force-stop apps in the background,
  which also cancels their alarms. If alarms go missing, exempt the app from the maker's battery
  restrictions.
- Alarm volume and Do Not Disturb are respected: with alarm volume at zero, or with a Do Not
  Disturb mode that blocks alarms, the alarm tone only vibrates or stays silent. A playlist alarm,
  which does not vibrate, stays silent.

## Project layout

```
app/src/main/java/com/example/calendaralarm/
  MainActivity.kt                  Permissions, calendar and sound pickers, next alarm, cards
  CalendarAlarmApp.kt              Notification channels, background job registration
  data/CalendarRepository.kt       Reads calendars and event occurrences
  data/Prefs.kt                    Chosen calendar, armed alarm, saved plan, snooze, playlist
  alarm/NextAlarmPicker.kt         The rules: events + snooze -> next alarm (unit-tested)
  alarm/PlannedAlarmCodec.kt       Text form of the saved plan (unit-tested)
  alarm/AlarmSound.kt              Playlist: lines -> playlist or alarm tone (unit-tested)
  alarm/AlarmCards.kt              Groups events into list cards; weekly repeats once (unit-tested)
  ui/AlarmCardViews.kt             Draws a card: label, time, days line, playlist, day circles
  alarm/AlarmScheduler.kt          syncNow(): read, pick, arm with setAlarmClock()
  alarm/AlarmReceiver.kt           Alarm fires -> start AlarmService
  alarm/AlarmService.kt            Sound, vibration, notification, snooze/dismiss, timeout
  alarm/AlarmActivity.kt           Lock-screen alarm UI
  music/YouTubeMusic.kt            YouTube Music's packages, service, browse and media IDs
  music/PlaylistBrowser.kt         Lists the library's playlists through its media browser
  music/PlaylistAlarmPlayer.kt     Plays a playlist as the alarm; reports when to fall back
  sync/CalendarSyncJobService.kt   Calendar-change and periodic background sync
  sync/SystemEventReceiver.kt      Re-arm after restart, update, clock or time-zone change
app/src/test/.../NextAlarmPickerTest.kt
app/src/test/.../PlannedAlarmCodecTest.kt
app/src/test/.../AlarmSoundTest.kt
app/src/test/.../AlarmCardsTest.kt
```
