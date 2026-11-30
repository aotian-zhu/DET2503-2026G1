# Arena Companion 1.0 — P2

An Android companion for **volunteer coordination at Narvik 2029**: assignments, facilities, briefings, coordinator conversations, issue reporting and shift handover. This final version builds on the team's latest P1 work, including task-result submissions.

## Open and run

1. Open this **P2** folder in Android Studio, selecting the directory containing settings.gradle.kts.
2. Install Android SDK **35** and Build Tools **35.0.0**. Use **JDK 17 or 21** for Gradle; Gradle 8.11.1 does not support JDK 25. Allow the initial dependency sync.
3. Select the **app** run configuration and an emulator/phone running Android **8.0 / API 26 or later**.
4. Run and choose **Explore the volunteer demo**. The demo needs no account or API key. It supports all local volunteer workflows, with clearly labelled fictional data.
5. To use existing team accounts, add the provided A2/course Supabase URL and public publishable/anon client key to Android Studio's generated local.properties, preserving sdk.dir:

~~~properties
SUPABASE_URL=https://YOUR_PROJECT.supabase.co
SUPABASE_ANON_KEY=YOUR_PUBLIC_CLIENT_KEY
~~~

Use an existing volunteer email/password. No registration or backend provisioning is performed by the Android app. Never use a service-role/admin key. local.properties is ignored; local.properties.example documents the optional fields. The existing SQL contracts are retained in supabase for the backend owner to review, not automatically applied.

On Windows, from this folder:

~~~powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
.\gradlew.bat :app:connectedDebugAndroidTest
~~~

Use ./gradlew on macOS/Linux after chmod +x gradlew. Automated real-backend tests are opt-in and skipped unless explicitly enabled with a designated account. Normal local/UI tests do not write to the group's service.

## Incident retry migration deployment

Before distributing this updated client, the backend owner must review and apply `supabase/migrations/20261201_incident_idempotency.sql` after `20260929_volunteer_workflows.sql` in a controlled environment, then deploy it through the team's normal process. The app and build scripts never apply migrations. No online migration was executed for this fix.

The migration adds `submit_incident_idempotent`, retains the P1 `submit_incident` signature, and prevents client deletion of photos referenced by incidents. Verify own-account reads, duplicate/concurrent UUID retries, task/location validation, MIME/size checks and concurrent photo deletion before rollout. Existing P1 snapshots load without the optional incident UUID; the new client persists one before sending. Old clients retain their RPC but do not gain cross-request idempotency.

Uncertain incident responses keep uploaded photos until a successful lookup proves they are unused; do not bulk-delete uploads without checking incident references. Permanently rejected task/read changes remain as account-isolated visible conflicts while unrelated changes and snapshots continue syncing. Unreadable or unsupported local snapshots stay untouched behind a retry-only error screen.

## Updating an existing phone

The final app is **1.0.0, version code 8**. It deliberately retains application ID **no.dte2503.volunteer.p1** and compatible local storage so it can update the P1 installation.

Build output: app/build/outputs/apk/debug/app-debug.apk. The validated local copy is deliverables/ArenaCompanion-v1.0.0-debug.apk.

On the Galaxy S24 Ultra, copy that APK to Downloads, open it in **My Files**, and choose **Update**. Keep the existing app installed to retain saved data. Under **You**, verify version 1.0.0. A teammate's debug certificate can differ; a signature-conflict message needs checking before uninstalling anything.

## Final product

- **Today:** shift briefing, progress, weather, next/nearest assignment, meeting-point distance and a shortcut to prepare the next shift's handover.
- **Tasks:** progress/filter assignments, reopen accidental completions, contact the coordinator, and submit result descriptions/photos with read-only review feedback.
- **Map:** interactive OpenStreetMap and foreground GPS; solid category colors, bold white symbols, dark outlines, a white halo and a yellow selection ring. Markers use at least 48 dp and have an extra-large outdoor setting. The palette stays saturated in dark mode.
- **Facilities:** search and category filters for the hub, first aid, toilets, food, information, parking, transport and rest/supplies. Names/symbols accompany colors. Demo event points are explicitly fictional.
- **Location:** accuracy, nearest-first points, straight-line distances and walking estimates, a selectable dashed direction line, and an accuracy-aware 150 m foreground arrival reminder. Foreground GPS requests fresh fixes even while stationary. Demo walk positions are clearly labelled.
- **Refresh:** drag down at the start of Today, Tasks, Inbox or You. On Map, pull the point list; the map retains its own pan/zoom gestures. The toolbar refresh remains an accessible alternative. Offline refresh explains the saved-data state.
- **Inbox:** briefings/announcements, read state, task activity and coordinator conversations with persistent drafts.
- **Shift handover:** outstanding assignments, completion counts, a saved note and honest pending-sync status. Preview and share through Android's chooser; works from cached data and does not share GPS coordinates.
- **Settings:** saved System/Light/Dark appearance, outdoor marker size and foreground arrival-alert preferences.
- **About:** purpose, project/domain, team credit and external-data/library acknowledgements. Individual credit names can be supplied by the team later.
- **On-site actions:** QR/checkpoint check-in with duplicate protection and incident reporting with drafts and optional photos.

Tablet/landscape layouts use a navigation rail; wide map layouts show the map and point list side by side. Forms/lists scroll, appearance options wrap, and controls have readable text labels and accessibility descriptions.

## Data, offline support and architecture

Repositories own network/persistence; a ViewModel exposes StateFlow to Compose. Coroutines and operation/refresh mutexes coordinate work. Dependencies are supplied centrally, with isolated files/services for UI tests. Android AtomicFile commits local changes before publishing them.

Saved tasks, facilities, profile/shift, announcements/conversations, message/incident/result drafts, task history, preferences, device observations and handover notes survive restarts. New fields have safe defaults for P1 snapshots. Demo facility enrichment preserves existing task progress and drafts.

Real-account task/read changes are coalesced in a persistent outbox and retried on reconnect/resume/refresh. Pending indicators distinguish local saving from server confirmation. Data and drafts are separated by account and demo mode.

Weather comes from Open-Meteo for the fixed Narvik coordinate; it has source/time labels and caching. The volunteer's GPS remains on-device. Map data comes from OpenStreetMap; only previously visited tiles may be cached.

## Testing

The app/test APKs build successfully. **55 unit tests and all 20 local Android cases passed**; lint reported **0 errors and 39 warnings**. The Android total includes a focused rerun after correcting two test-readiness waits. The suite covers repositories, storage/results, navigation, filtering, P1 compatibility and handover/account isolation. Detailed methods and observations are in the repository's docs/TEST_REPORT.md.

| Test scenario | Expected | Observed |
| --- | --- | --- |
| Facility symbol contrast | White symbols have at least 4.5:1 contrast on every category color | Passed for all eight categories. |
| Five destinations and task undo | Navigate between tabs, advance a task and reopen an accidental completion | Passed on Android. |
| Search plus category filtering | Query/category both apply and results remain usable with the keyboard open | Passed in unit and Android UI checks, including empty/reset cases. |
| Pull-to-refresh | A real gesture requests fresh data; offline refresh explains the saved-data state | Passed on Android with controlled weather/connectivity sources. |
| P1 saved data and new facilities | Keep task progress/theme/drafts and add missing demo points once | Passed in compatibility tests and a controlled Android update from the P1 APK to the final 1.0 APK. |
| Handover preferences and account changes | Persist notes/preferences and prevent cross-account disclosure | Passed in Android recreation checks and unit tests, including an account change during a pending save. |
| Invalid note edits | Overlong/logged-out edits preserve prior data | Passed. |
| Offline task/read synchronization | Preserve/coalesce pending state across failure and retry | Passed with controlled services. |
| Arrival accuracy and repeated fixes | Do not claim arrival from poor GPS or alert repeatedly | Passed. |
| Stationary Android GPS | Keep identical fixes fresh beyond 60 seconds | Passed for over 75 seconds at approximately 5 m accuracy with injected Android GPS. |
| Real network loss and reconnection | Show offline state immediately and recover without restarting | Passed using the emulator's actual network controls. |
| Offline process restart | Keep a changed task, theme, draft and facilities after force-stop/relaunch | Passed: task_03 remained In progress, with the existing draft/theme and all nine facilities retained. |
| Task-result submission | Stable drafts/IDs, review restrictions and failure recovery | Passed with controlled services. |

Native Android permission denial/recovery, location-service recovery, offline GPS and light/dark map appearance were also checked. Emulator GPS injections are distinct from a physical phone's sensor readings. Live account authentication/RPC/photo upload and physical S24 Ultra results are not claimed as tested.

The app's **You → Check this device** log lets the team save and export genuine physical-phone observations. It does not pre-fill successful results.

## Known issues and limitations

- Demo shifts, people and event facilities are fictional. Demo messaging/check-ins/results stay on the device and do not represent server operations or real review.
- Live account authentication, review/storage RPCs and photo upload depend on the provided team's backend, deployed contracts and account permissions. Controlled tests do not prove a live deployment.
- Reopening is available for accidental completions until a result is submitted/approved; an active review locks it, following the team's backend contract.
- GPS can be delayed or inaccurate indoors. Tracking and arrival alerts run only while the app is visible; there are no background tracking/push notifications.
- Walking estimates assume 4 km/h over straight-line distance. The dashed direction line is not a routed, accessible or terrain-aware walking path; it is limited to destinations within 20 km.
- New map imagery needs internet. Cached markers/data and GPS do not guarantee offline tiles for unvisited locations or zoom levels.
- Messages, incident/check-in submissions and task-result submissions need connectivity for real accounts. Their drafts are retained; the app does not claim all operations are automatically queued.
- The outbox handles this device's task/read changes; general cross-user conflict resolution and a coordinator administration UI are outside this Android client.
- Photo access may be revoked by Android; reselect an inaccessible attachment. JPEG/PNG/WebP up to 5 MB are accepted.
- The UI is English. No AI, nearby-person tracking or unsupported background sensor feature is claimed.
- Uninstalling/clearing data removes local drafts and caches.

## P2 delivery

P2 asks for a **five-minute** demonstration, rather than P1's ten-minute recording. Use docs/PHONE_RECORDING_GUIDE.md to show the real phone GPS, core workflows and final improvements. Do not reuse the older P1 video as evidence for this version.

In the GitHub working copy, after recording, save deliverables/ArenaCompanion-P2-5min-demo.mp4 and run:

~~~powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\package.ps1 -TeamName G1
~~~

This produces deliverables/DTE_2503_26_G1_P2.zip containing the Android Studio project, final P2 video and this README. Credentials, APKs, IDE files, caches, build output and development logs are excluded. Submit through the course's required channel; GitHub sharing is separate.

## Credits

G1 development team. Map data © OpenStreetMap contributors (openstreetmap.org/copyright), rendered by osmdroid. Weather: Open-Meteo (CC BY 4.0). QR scanning: ZXing Embedded. UI: Jetpack Compose, Material 3/Material Icons and code-drawn mountain branding.
