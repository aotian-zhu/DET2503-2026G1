# P2 validation — Arena Companion 1.0.0

Validation dates: **29–30 November 2026**. Version code **8**. Android application ID **no.dte2503.volunteer.p1** is retained for updates.

## Completed checks

- Final app APK and Android test APK: **build successful**.
- Unit tests: **55 passed, 0 failures/errors** — 23 repository, 6 arrival, 6 location, 9 task-result and 11 final-release cases.
- Local Android coverage: **all 20 cases passed** on Android 35. The final full run passed 18; the two remaining cases passed after correcting their rotation/list-readiness waits. No application assertion was removed.
- Android lint: **0 errors, 39 warnings**, including existing dependency/API/style advice.
- Script syntax: build, packaging and local upgrade-check helpers parsed successfully.
- APK signing: the final version and the prior 0.5.2 APK use the same signing certificate.
- APK compatibility: minimum API 26, target/compile API 35, ARM64/ARMv7/x86/x86_64 included.
- Configured Supabase authentication settings endpoint: **HTTP 200**, read-only check. This does not prove volunteer sign-in or database/RPC permissions.
- Final copied APK equals the built APK, SHA-256 **59F9DF1D334ADF97280C9F85EEB71A333428B1664AF1BD086E14C70EAABEFBDB**.
- Packaging dry run: **69 portable archive entries**, containing only the source project, video slot and README; generated outputs/configuration excluded. The temporary fixture was removed. A real new P2 recording is still required.

Environment: Windows, JDK 21.0.11, Gradle 8.11.1, AGP 8.9.1, Android SDK/Build Tools 35. Final device checks used a workspace-only Android 35 AOSP emulator; earlier permission/appearance checks also used a read-only Pixel 10 instance. Builds use one Gradle worker and a 1 GB heap. Missing checker dependencies were downloaded before the successful lint run.

## Expected and observed results

| Scenario | Expected | Observed | Method |
| --- | --- | --- | --- |
| Every facility's white symbol on its category color | Contrast at least 4.5:1; distinct textual symbols | Passed for all eight categories | FinalReleaseTest |
| Search using mixed case/spaces and a category | Matching points only; category and text combine correctly | Passed, including empty results and resetting the filter | FinalReleaseTest |
| Read a P1-format snapshot | Draft/theme preserved; new settings receive safe defaults | Passed | FinalReleaseTest |
| Enrich old demo facilities | New points added once; saved task progress/draft unchanged | Passed after repeated initialization | FinalReleaseTest |
| Save preferences and handover text | Values survive serialization/recreation | Passed in serialized local-store tests | FinalReleaseTest |
| Switch accounts during a pending handover save | Text must not leak into another account or demo | Passed, including the simulated concurrent switch | FinalReleaseTest |
| Reject overlong or logged-out handover edits | Keep the previous note; reject invalid writes | Passed | FinalReleaseTest |
| Build a handover with pending changes | Show outstanding work and honest local/server status; exclude GPS coordinates | Passed | FinalReleaseTest |
| Repeat arrival/boundary/coarse fixes | Accuracy-aware entry/exit; no repeated entry alerts | Passed | ArrivalMonitorTest |
| Queue task/read changes and fail/retry service calls | Preserve/coalesce pending data and isolate accounts | Passed with controlled services | ArenaRepositoryTest |
| Save/submit/retry task results | Preserve stable drafts/IDs, respect completion/review rules and handle failures | Passed with controlled services | TaskResultsTest |
| Actual pull gestures, settings persistence and landscape navigation | UI actions work and recreate correctly | All six P2 screen cases passed on Android 35 | FinalReleaseDeviceTest |
| P1 saved data across 1.0 APK updates | Preserve saved task/theme/draft and add demo facilities | Passed: task_02 DONE, DARK appearance and task_03 draft retained; facilities increased from 5 to 9 | Controlled Android APK updates with synthetic P1 saved data |
| Location permission denied, then granted | Keep markers usable after denial; recover position after permission | Passed: denial guidance and Settings action shown; granting permission restored approximately 5 m accuracy | Native Android permission dialog and injected emulator GPS |
| Stationary GPS beyond the freshness timeout | Repeated fixes at the same coordinates remain fresh for at least 75 seconds | Passed: GPS accuracy remained approximately 5 m, with no stale-location warning | Repeated identical Android GPS-provider injections; no Demo walk |
| Location services off and on | Explain disabled services and recover after re-enabling | Passed: disabled-location guidance appeared and GPS fixes recovered | Android location-service toggle |
| Actual network loss and reconnection | Show offline state without restarting; clear it after a validated connection returns | Passed: no active Android network produced the offline banner; network 101 restored the online UI | Wi-Fi/mobile-data/airplane-mode changes and Android connectivity inspection |
| Offline task update and real process restart | Save the change and retain existing information after force-stop/relaunch | Passed: task_03 TODO → IN_PROGRESS survived, along with DARK theme, the existing message draft and all nine facilities | UI task action while offline, force-stop, cold relaunch and private-file inspection |
| GPS and map points offline | Continue showing saved points and GPS without network access | Passed: approximately 5 m GPS accuracy and saved markers remained available with the offline banner | Injected Android GPS with no active network; cached map imagery |
| Facility colors in light and dark themes | Readable symbols, borders and category distinctions in both appearances | Passed in visual review; white-symbol contrast also passed the unit checks | App screenshots and contrast calculations |

## Runtime verification

Runtime checks exposed and resolved keyboard-obscured map results, clipped navigation on short landscape displays, and stationary fixes being filtered out before the freshness timeout. GPS now requests updates without requiring movement.

The real-radio check also exposed an outdated connectivity snapshot during callbacks. The monitor now uses supplied capabilities and immediately marks the last default network lost, following the [Android callback guidance](https://developer.android.com/reference/android/net/ConnectivityManager.NetworkCallback). Loss, reconnection, offline GPS and offline process restart were then verified on Android.

The UI harness now waits for message saving, completed rotation and lazy-list visibility instead of assuming immediate completion. RealBackendDeviceTest and TaskResultsDeviceTest remain opt-in and are not counted as live-service passes. Physical S24 Ultra testing and real account authentication/RPC/photo behavior were not performed here. No live database, accounts or assignments were changed. P1 source and recordings were preserved.
