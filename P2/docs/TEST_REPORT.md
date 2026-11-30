# P2 validation — Arena Companion 1.0.0

Validation dates: **29–30 November 2026**. Version code **8**. Android application ID **no.dte2503.volunteer.p1** is retained for updates.

## Completed checks

- Final app APK and Android test APK: **build successful**.
- Unit tests: **55 passed, 0 failures/errors** — 23 repository, 6 arrival, 6 location, 9 task-result and 11 final-release cases.
- Android lint: **0 errors, 39 warnings**, including existing dependency/API/style advice.
- Script syntax: build, packaging and local upgrade-check helpers parsed successfully.
- APK signing: the final version and the prior 0.5.2 APK use the same signing certificate.
- APK compatibility: minimum API 26, target/compile API 35, ARM64/ARMv7/x86/x86_64 included.
- Configured Supabase authentication settings endpoint: **HTTP 200**, read-only check. This does not prove volunteer sign-in or database/RPC permissions.
- Final copied APK equals the built APK, SHA-256 **6ACCB31A15D49D5DC064011B4E2826AB68D4421C185A8AF0B324410C0013B806**.
- Packaging dry run: **69 portable archive entries**, containing only the source project, video slot and README; generated outputs/configuration excluded. The temporary fixture was removed. A real new P2 recording is still required.

Environment: Windows, JDK 21.0.11, Gradle 8.11.1, AGP 8.9.1, Android SDK/Build Tools 35. Low-memory settings use one Gradle worker and a 1 GB heap. The first compile found a map-variable naming conflict, which was fixed; offline lint initially lacked cached tooling, which was downloaded before the successful check.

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
| P1 APK → final 1.0 APK update on Android | Preserve saved task/theme/draft and add demo facilities | Passed: task_02 DONE, DARK appearance and task_03 draft retained; facilities increased from 5 to 9 | Both APKs installed in a read-only emulator with synthetic P1 saved data |
| Actual GPS/permission recovery, offline restart and map appearance | Correct source/accuracy labels, preserved data and readable UI | Not yet run for P2 | Manual device/emulator checks pending |

## Runtime verification

The earlier disk-space constraint is resolved and the temporary read-only Pixel 10 emulator now starts. A controlled P1-to-P2 update retained saved task progress, appearance and a message draft, while adding the missing demo facilities. The final APK is being rechecked after fixing keyboard-obscured map results and making the navigation rail scroll on short landscape displays.

Twenty local Android tests passed on the GPS-corrected APK, including all six P2 regressions. A subsequent real airplane-mode check exposed a racy connectivity callback; its correction is being validated. RealBackendDeviceTest and TaskResultsDeviceTest are opt-in and are not counted as live-service passes.

The unchanged-position GPS regression passed for over 75 seconds with approximately 5 m accuracy. The remaining real-radio offline/reconnect and restart checks are in progress. Physical-phone observations and real account authentication/RPC/photo behavior remain separate from controlled tests. No live database, accounts or assignments were changed. P1 source and recordings were preserved.
