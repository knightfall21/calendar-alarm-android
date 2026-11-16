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

When an alarm fires it plays your default alarm sound on the alarm volume, vibrates, and shows a
full-screen alarm over the lock screen with **Snooze** (10 minutes) and **Dismiss**. An
unanswered alarm stops after 10 minutes and leaves a "Missed alarm" notification.

## Setup

1. In Google Calendar, create a calendar just for alarms (for example "Alarms") and make sure
   it is set to sync on the phone (Google Calendar app > Settings > the calendar > Sync).
2. Install the app, open it, and tap **Allow** on each row under Permissions.
3. Tap **Choose calendar** and pick the alarms calendar.
4. Tap **Test alarm in 10 seconds** and lock the screen to check sound and the alarm screen.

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
- To make that possible, the times and titles of the upcoming alarms are kept in Android's
  device-protected storage, which is readable before the screen lock is entered, as the stock
  Clock's alarms are. Nothing else from the calendar is stored.
- An event that starts while the phone is switched off is skipped, not rung late.
- Some phone makers (Xiaomi, Huawei, some Samsung settings) force-stop apps in the background,
  which also cancels their alarms. If alarms go missing, exempt the app from the maker's battery
  restrictions.
- Alarm volume and Do Not Disturb are respected: with alarm volume at zero, or with a Do Not
  Disturb mode that blocks alarms, the alarm only vibrates or stays silent.

## Project layout

```
app/src/main/java/com/example/calendaralarm/
  MainActivity.kt                  Permissions, calendar picker, next alarm, alarm cards
  CalendarAlarmApp.kt              Notification channels, background job registration
  data/CalendarRepository.kt       Reads calendars and event occurrences
  data/Prefs.kt                    Chosen calendar, armed alarm, saved plan, pending snooze
  alarm/NextAlarmPicker.kt         The rules: events + snooze -> next alarm (unit-tested)
  alarm/PlannedAlarmCodec.kt       Text form of the saved plan (unit-tested)
  alarm/AlarmCards.kt              Groups events into list cards; weekly repeats once (unit-tested)
  ui/AlarmCardViews.kt             Draws a card: label, time, days line, day circles
  alarm/AlarmScheduler.kt          syncNow(): read, pick, arm with setAlarmClock()
  alarm/AlarmReceiver.kt           Alarm fires -> start AlarmService
  alarm/AlarmService.kt            Sound, vibration, notification, snooze/dismiss, timeout
  alarm/AlarmActivity.kt           Lock-screen alarm UI
  sync/CalendarSyncJobService.kt   Calendar-change and periodic background sync
  sync/SystemEventReceiver.kt      Re-arm after restart, update, clock or time-zone change
app/src/test/.../NextAlarmPickerTest.kt
app/src/test/.../PlannedAlarmCodecTest.kt
app/src/test/.../AlarmCardsTest.kt
```
