# P2 validation — Arena Companion 1.0.1

Validation date: **2 December 2026**. Version code **9**. Application ID **no.dte2503.volunteer.p1** is retained for P1/P2 updates.

## Results

- App and Android test APKs: build successful with JDK 21.0.11, Gradle 8.11.1 and Android SDK 35.
- Unit tests: **78 passed, 0 failures/errors** — 41 repository, 5 incident transport, 6 arrival, 6 location, 9 task-result and 11 final-release cases.
- Local Android tests: **all 25 distinct cases passed** on the isolated AOSP Android 35 emulator. The full run passed 24; the conflict-review case passed on its focused rerun after the test awaited enabled buttons before each decision. Earlier attempts pressed controls while refresh intentionally disabled them. No product assertion was removed.
- Android lint: **0 errors, 15 warnings** in the offline build. Warnings are retained in the generated report; a clean lint-error result does not mean there are no advisory findings.
- APK: **21,818,204 bytes**, SHA-256 **7930742BE8B97620B91AE424515BB13C274AC31EB57F26C3B78B9F33B8A935A2**. The deliverables copy matches the build output.
- Signing certificate SHA-256: **7b9b7f4b570975f76c209da50fe1268e989be3e59d57e903a1e39fc06d5c1fba**, matching the earlier P1/P2 APKs.
- APK metadata: version 1.0.1/code 9, minimum API 26, target/compile API 35; ARM64, ARMv7, x86 and x86_64 libraries included.
- Packaging preflight: **74 readable archive entries**, exactly the P2 source project, video slot and README. New tests and the incident migration are included. Credentials, APKs, caches, IDE settings and generated output are excluded. A clearly labelled fixture video existed only in a disposable copy; that fixture and ZIP were removed. No actual submission ZIP was produced.
- Build/packaging PowerShell helpers parse successfully. Source whitespace check passed.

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
| P1 APK to 1.0.1 update | Preserve prior progress/theme/draft and add missing facilities | Passed on Android: task_02 DONE, DARK appearance and task_03 draft retained; facilities increased from 5 to 9. |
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

Source and the tested 1.0.1 APK are prepared. The P2 five-minute phone recording is not yet in deliverables, so the final submission ZIP is pending. README includes setup, test observations, known limitations and the packaging command. The phone guide covers the real sensor demonstration and team presentation. The older P1 source/video and the user's unrelated P1 guide edits were preserved.
