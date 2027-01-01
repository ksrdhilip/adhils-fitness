# Offline use, sync, privacy and health readings

## Three separate layers

```text
            ADhils Fitness (Android / iPhone)
     diary, workouts, food data: saved on the phone first
              |                          |
      AI service (HTTPS)          Home server (your network)
      any internet connection     sync only, each kind opt-in
              |
        Google Gemini
```

| | AI assistant | Personal sync |
|---|---|---|
| Address | Settings > AI assistant | Settings > Home server |
| Sign-in | Access code, stored for that address only | Shared key, never sent |
| Permission | Coach and photos, each on its own | Each kind on its own |
| Queue and retries | Photos, from 30 seconds up to 15 minutes | Changes, from 1 up to 15 minutes |

Neither waits for the other. Both also try again as soon as the phone gets a connection, while the app is open.
Without an AI address the older setup stays in use: the home backend answers AI requests too.
Changing the AI address withdraws earlier AI permissions, because they were given for a different service.

## What works without a network

The phone is the primary copy. Everything in the first table reads and writes local storage only.

| Works fully offline | Notes |
|---|---|
| Daily suggestion, rest days, swaps, "no gym today" | Rules on the phone; no AI |
| Activity coach | Fixed rules on the phone; no AI |
| Food search, recipes, saved meals, macros, trends, meal ideas, day plan | 9,353 USDA foods and 213 estimated recipes are in the app |
| Water, food by hand, sleep diary, habits, wind-down reminder | |
| Taking and keeping food photos | Calories need your entry or an estimate |
| Starting, logging, editing and finishing workouts, timers | Saved after every change |
| Workout generator, gentle gym plan, routines, exercise library | |
| History, recovery, records, body weight, check-ins with photos | |
| Profiles, equipment, exclusions, reminders | |
| Camera coach | Pose detection runs on the phone |
| Health readings | From the phone's own health store |

| Needs the AI service (or the home backend in the older setup) | When it can't be reached |
|---|---|
| AI chat answers | The app says the coach is unavailable; questions aren't queued |
| AI-written plans | Uses the phone's own generator |
| AI photo analysis | Check-in is saved; analysis isn't retried automatically |
| Food photo analysis | Says "Saved on this device. Waiting for AI analysis." and adds nothing to the total |
| Label photos, AI meal ideas, product lookup | Says so; type the values instead. Saved products work offline. Checking a label's values works offline too |

When the AI service doesn't know a barcode, or isn't set up, the user can tap "Look on Open Food Facts". Only then does the phone
contact openfoodfacts.org directly. It sends the barcode number and a generic app name, with no account, profile, photo or token.

Sync needs the home server. Until it can be reached, changes wait on the phone.

Some exercise pictures and videos aren't bundled and need the internet the first time.

## Sync

Off until turned on for a profile. Each kind has its own switch: workouts and recovery, food diary, water, sleep diary, habits, saved meals. Only the first is on by default, as before. Chats, photos, targets, household measures, health readings, coach choices, video links and the workout in progress are never synced.

- Turning a kind off stops it and leaves the server's copy alone. Turning it on again reads the server from the start.
- Totals aren't sent. They are worked out from the entries, so nothing is counted twice.
- "Only on Wi-Fi" holds sync back on metered connections. It doesn't affect AI.
- A home server from before this version is offered only the kinds it knows.

- What is waiting is worked out by comparing the data with a ledger saved in the same file, so a restart can't lose or reorder it.
- Each record has a revision. The backend accepts a change only if it names the revision it replaces. A repeat after a lost reply has the same hash and is not applied twice.
- If both copies changed, both are kept and the user chooses. The backend also keeps replaced versions in `sync_history`.
- While the app is open it retries waiting changes every minute, backing off to 15 minutes. It does not sync while closed.
- If the backend database is restored from an older copy, the app notices and compares everything again.
- A profile is registered on the backend only when you use sync, an AI feature or **Sync Profile**.
- Each phone profile registers as its own backend user. Joining two phones to one profile is not built.

## Backend connection

The app no longer sends the backend key. For each request the backend must first answer a random challenge with proof that it holds the same key. Only then does the app send the request, encrypted and authenticated with one-time keys (`SecureChannel.kt`, `backend/secure_channel.py`). A device on another network that has the same address gets a random number and nothing else.

The first contact also returns the backend database's ID. If a later backend has a different ID, nothing is sent until the user accepts it.

Limits: this is a small custom protocol built from HMAC-SHA256 and needs independent review. It has no forward secrecy. Use HTTPS for anything beyond a home network, and don't expose the backend to the internet. Android still blocks plain HTTP except to the emulator and the device itself, so an Android phone needs an HTTPS backend address.

**The backend must be updated and restarted together with the app.** It adds tables on start and doesn't change existing rows. The direct `X-API-Key` routes still work for older builds, but photos from them are no longer sent for AI analysis because they carry no consent.

## Stored data

- A snapshot that exists but can't be read is never treated as a new install. Saving stops and the app offers: try again, use the copy from the last good launch, or start empty. The unreadable file is kept.
- Android never falls back to writing unencrypted data.
- The saved file keeps its version. New fields have defaults, so older files open unchanged. An older app version would ignore the new fields and drop them when it next saves.
- "Clear data" removes the profile's records and check-in photos from the phone. "Delete backend copy" is separate.
- Copies set aside as damaged (`*.damaged-*`) are not deleted by "Clear data".

## Food photos and nutrition

- Off until you allow it. The phone makes the picture smaller and removes location and other metadata. It then goes to the AI service and Google Gemini, with the names of up to 10 meals you saved.
- The AI names each food and estimates its weight. The phone finds each food in its own data and does the arithmetic. A food is used only if its name or a known spelling matches and its energy is plausible; otherwise the entry says "AI estimate".
- Every number says where it came from: database values, estimated recipe, AI estimate, label, your entry, or corrected by you.
- Entries keep a copy of the values used. Updating the food data never changes the diary.
- Missing nutrients stay unknown. A total with gaps is marked as incomplete.
- Your change always wins over an answer that arrives later. A waiting photo keeps its original date. Its ID lets the service recognise a repeat; analysing it only once after a lost reply depends on the service honouring that ID.
- Permission is checked again just before sending. Withdrawing it, deleting the entry or removing the profile cancels the request.
- A corrected weight, a saved recipe or a bowl size is used again only if you choose that, for that food only.
- Limits: weights judged from photos can be far off, and oil can't be seen. Don't use them for medical decisions.

See [nutrition data](nutrition-data.md) for sources and [contracts](ai-and-nutrition-contracts.md) for the AI interface.

## Health readings

Optional and read-only, with one switch per reading and per profile. Only one profile on a phone can be linked, because the phone's health data belongs to one person. Each reading keeps the source app, device and whether it was typed in, when the platform says so. Missing data stays missing.

| Reading | Apple Watch via Apple Health | Galaxy Watch 4 via Samsung Health and Health Connect | Garmin via Garmin Connect |
|---|---|---|---|
| Steps | Yes | Yes | Yes |
| Active calories | Yes, if the watch writes it | Not on Samsung's list, so expect none | Yes |
| Heart rate | Yes, if the watch writes it | Yes | Yes |
| Resting heart rate | Yes | Not on Samsung's list | Not on Garmin's list |
| Sleep and stages | Yes (stages need iOS 16) | Yes | Sleep yes; stages unconfirmed in Apple Health |

This table comes from vendor documentation, not from devices. Garmin writes to Health Connect only on Android 14 or later. Garmin's own APIs need approval or are limited to personal, non-commercial use, so they aren't used. HRV is left out because Apple reports SDNN and Health Connect reports RMSSD, which can't be compared. Apple doesn't tell apps that reading was refused, so "no data" can mean either.

Sources: [Samsung](https://developer.samsung.com/health/blog/en/accessing-samsung-health-data-through-health-connect), [HealthKit privacy](https://developer.apple.com/documentation/healthkit/protecting-user-privacy), [Health Connect aggregates](https://developer.android.com/health-and-fitness/health-connect/aggregate-data), [Garmin to Health Connect](https://support.garmin.com/en-US/?faq=JToBEy0jfe6pIygark2Ui5), [Garmin to Apple Health](https://support.garmin.com/en-US/?faq=lK5FPB9iPF5PXFkIpFlFPA).

## Activity coach

The Coach tab lists suggestions worked out on the phone from finished workouts. Each one shows the data used, its dates and its source. Fixed rules (`ActivityCoach.kt`) cover:

| Suggestion | Needs |
|---|---|
| Try a little more, or ease off | Logged reps, weight and effort for that exercise in the last 4 weeks |
| An exercise has levelled off | 5 sessions over at least 3 weeks |
| Take an easier day | 6 training days in 7, a week well above your usual, or very high effort |
| A smaller weekly goal | 4 weeks of history |
| A neglected muscle group | 4 training days in 4 weeks, and an exercise you allow for it |
| Log effort | 9 sets in 2 weeks, most without effort |
| Short nights, fewer steps | Separate permission; 4 of 7 nights, or 5 full days in each of 2 weeks |

- Nothing changes until the user confirms it. A chosen weight applies the next time a workout is made and ends once that exercise is logged. A workout already started never changes.
- Suggestions can be dismissed for two weeks or for good, and brought back.
- Worse symptoms reported after a gentle gym session pause every training suggestion.
- What couldn't be checked is listed with the reason. Partial days don't count as daily totals.
- Allowing sleep or steps for coaching also reads the previous 14 days of that reading.
- Limits: thresholds are general rules of thumb, not validated for any one person. Typed restrictions are shown as a caution but aren't interpreted. The coach doesn't diagnose, and it doesn't use heart rate, photos or chats.

## Tests

- `./scripts/build.sh :core:jvmTest :shared:testDebugUnitTest`
- `python3 -m unittest nutrition/test_nutrition_data.py`
- `python3 -m unittest backend/tests/test_backend.py` with the backend's Python environment. It copies the code to a temporary folder and never opens the real database, uploads or `.env`.
