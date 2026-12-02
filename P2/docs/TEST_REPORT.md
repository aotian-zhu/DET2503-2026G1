# P2 validation — Arena Companion 1.0.2

Validation date: **2 December 2026**. Version code **10**. Application ID **no.dte2503.volunteer.p1** is retained for P1/P2 updates.

## Results

- App and Android test APKs: build successful with JDK 21.0.11, Gradle 8.11.1 and Android SDK 35.
- Unit tests: **78 passed, 0 failures/errors** — 41 repository, 5 incident transport, 6 arrival, 6 location, 9 task-result and 11 final-release cases.
- Local Android tests: **all 25 cases passed in one run (32.834 seconds)** on the isolated AOSP Android 35 emulator after the map patch. All 78 unit tests also passed again.
- Android lint: **0 errors, 15 warnings** in the offline build. Warnings are retained in the generated report; a clean lint-error result does not mean there are no advisory findings.
- APK: **21,818,204 bytes**, SHA-256 **B72D8ADC8F3D3E7E5663704DF55DC39F40B07001CE91D0D97A7B33A4AE3BCE46**. The deliverables copy matches the build output.
- Signing certificate SHA-256: **7b9b7f4b570975f76c209da50fe1268e989be3e59d57e903a1e39fc06d5c1fba**, matching the earlier P1/P2 APKs.
- APK metadata: version 1.0.2/code 10, minimum API 26, target/compile API 35; ARM64, ARMv7, x86 and x86_64 libraries included.
- Packaging preflight: **74 readable archive entries**, exactly the P2 source project, video slot and README. New tests and the incident migration are included. Credentials, APKs, caches, IDE settings and generated output are excluded. A clearly labelled fixture video existed only in a disposable copy; that fixture and ZIP were removed. No actual submission ZIP was produced.
- Build/packaging PowerShell helpers parse successfully. Source whitespace check passed.

## Expandable-map patch

Version 1.0.2 adds **Expand map** beside Tasks/Facilities. It hides the list and app navigation, retaining GPS/source labels, OSM credit and the existing map controls. Collapse or Android Back restores the Map page, facility mode and list. The normal preview is also taller. The same MapView composition is resized, preserving its zoom/pan; selecting a point while expanded restores its card when the list returns.

Manual Android checks passed for expansion, zoom/pan, Collapse and Back. The expanded view was visually inspected, and screenshots before/after collapsing and reopening show the same panned/zoomed view. The P1 → 1.0.2 update retained task progress, theme, draft and all nine facilities. The existing Android suite also rechecked landscape navigation and keyboard-visible search. No new backend or sensor functionality was introduced in this patch.

The native permission, 81-second stationary-GPS, offline-restart and radio-recovery observations in the table below were collected on 1.0.1 earlier on the same date. They are baseline service checks; the map patch's full-screen interaction checks and repeated unit/Android suite results are stated separately above.

## Expected and observed results

| Scenario | Expected result | Observed result / method |
| --- | --- | --- |
| Five tabs, task progress and undo | Navigate normally; reopen accidental completions where review permits | Passed in ArenaDeviceTest; reviewed results remain locked. |
| Facility search and categories | Combine query/category, handle empty results and keep the list usable with the keyboard | Passed in unit and FinalReleaseDeviceTest checks. |
| Pull down to refresh | Gesture invokes a real refresh; offline use explains saved data | Passed using controlled weather/connectivity sources on Android. |
| Appearance, handover and account isolation | Save preferences/notes and prevent cross-account disclosure | Passed in unit and Android recreation checks, including a concurrent account-change case. |
| Offline task/read outbox | Coalesce local intent, survive restart and retry failures | Passed in repository tests and actual Android AtomicFile storage tests. |
| Permanent server rejections | Preserve rejected intent without blocking unrelated writes or a fresh snapshot | Passed with controlled backend errors; conflicts persist per account. |
| Review saved changes | Show attempted/server versions; keep server or retry; prevent reopening reviewed results | Passed in SyncReviewDeviceTest, including activity recreation and cleared conflicts. |
| Report controls during a delayed send | Disable category, description, task, location, photo and send controls until completion | Passed in IncidentSubmissionDeviceTest with a delayed backend. |
| Report response loss and cancellation | Reuse the saved UUID; recover committed results and preserve uncertain/referenced photos | Passed in repository and controlled HTTP transport tests. These do not prove live SQL concurrency. |
| Demo receipt followed by draft-clear failure | Retry after restart without another report or attachment | Passed: same receipt, one saved report and one photo write. |
| Missing incident RPC | Preserve the report identity and provide a useful coordinator-facing error | Passed in controlled transport test; no legacy submission fallback. |
| Damaged/future local snapshot | Block writes without resetting data; retry after valid data is restored | Passed in StorageDeviceTest and StartupRecoveryDeviceTest on Android. |
| P1 APK to 1.0.2 update | Preserve prior progress/theme/draft and add missing facilities | Passed on Android: task_02 DONE, DARK appearance and task_03 draft retained; facilities increased from 5 to 9. |
| Android location permission denied/re-enabled | Keep map points usable after denial and recover GPS after permission | Passed using the actual Android permission dialog, then native permission restoration: guidance/Settings action shown, approximately 5 m GPS recovered. |
| Stationary GPS freshness | Identical fresh fixes remain usable beyond the 60-second timeout | Passed for **81 seconds** at approximately 5 m accuracy using Android GPS-provider injections; Demo walk was off. |
| Actual network loss and reconnection | Show offline state without restarting and clear it after validated connectivity returns | Passed: native Android default network became none; network 104 and the online UI returned after restoring connectivity. |
| Offline task edit and force-stop/relaunch | Keep the committed change and existing saved information | Passed: task_03 TODO → IN_PROGRESS, DARK theme, prior draft and all nine facilities survived. |
| GPS and map points offline | Retain points/distances without promising unvisited map tiles | Passed with approximately 5 m GPS and offline map guidance while Android had no default network. |
| Strong facility markers | Distinct saturated categories, white symbols and visible outlines | Passed visual review of the final dark-theme screen; all eight category colors passed the 4.5:1 white-symbol contrast test. Physical sunlight readability still needs the phone check. |

## Review of the teammate update

Integrated commit **b796221** from 1 December using a fast-forward update. Reviewed its incident UUID persistence, response-loss recovery, photo ownership/cleanup, account guards, pending-write rejection handling, startup retry, local-store initialization guard, tests and SQL contract.

The follow-up fixes retained conflicts that previously had no resolution action, cleared superseded/acknowledged conflicts, bounded the connection banner, serialized read changes against replay and reused a previously saved demo receipt after a final storage-write failure. It also provides a clear unavailable-service error, updates the About credits to the supplied display names and advances the patch version.

## Backend and physical-device boundaries

The configured Supabase authentication settings endpoint returned **HTTP 200** on 2 December. The connected management account lacks permission for the team's project, so the incident migration, live account authentication, RPC permissions, storage policies and real synchronization **could not be verified**. No live schema, accounts, assignments or reports were changed.

The supplied incident migration was reviewed for authenticated ownership, per-ID locking, validation, restricted execution, P1 RPC compatibility and protection of referenced photos. It still needs the backend owner's controlled deployment/verification, including concurrent same-ID submissions and concurrent photo deletion. Do not interpret mock HTTP success as database validation.

RealBackendDeviceTest and TaskResultsDeviceTest are opt-in live-service tests and were excluded. The S24 Ultra was not connected, so physical GPS, camera/photo selection, installation and outdoor readability must be checked by the team. Emulator GPS injections exercise Android's location provider; they are separate from Demo walk and from physical sensor evidence.

Earlier 29–30 November validation also checked light/dark map appearance, location-service off/on recovery, short landscape navigation, keyboard-visible results and P1 migration. The current Android suite rechecks navigation, layout, filtering and persistence; the current native checks above identify what was repeated on 1.0.1.

## Final delivery status

The supplied P2 recording was packaged with the tested 1.0.2 source and README as **deliverables/DTE_2503_26_G1_P2.zip** on 2 December. The video is **5 minutes 8.58 seconds**, 1080 × 2340, with an AAC stereo audio track. Its original bytes were preserved when renaming it to the required filename.

The ZIP contains **74 files** and exactly three top-level items: **P2/**, **ArenaCompanion-P2-5min-demo.mp4** and **README.md**. Every entry was read and its SHA-256 compared with the original file, including the complete video. Credentials, APKs, generated output, caches and developer files were excluded. ZIP size: **407,097,071 bytes**; SHA-256: **6A3D0A6264F612D10C992CFE21FD53A8BD09430FC05EF08432A7E11FAC24929C**.

Video duration/tracks and archive integrity were checked during packaging; the recording's visual/narration content was not reviewed. The live-backend verification boundaries above still apply. Deliverables remain local and ignored by Git. README includes setup, test observations and known limitations; the older P1 source/video and the user's unrelated P1 guide edits were preserved.
