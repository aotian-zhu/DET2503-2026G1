# P2 phone update and five-minute demonstration

## Update the Galaxy S24 Ultra

Connect by USB → File transfer. Copy deliverables/ArenaCompanion-v1.0.2-debug.apk to the phone's Download folder. In My Files → Downloads, tap it and choose **Update**. Keep the existing installation/data. Allow My Files to install the known project APK if requested; if Samsung explicitly blocks it with Auto Blocker, temporarily change that setting only for this installation and restore it afterward.

Open **You** and verify version **1.0.2**. Check an existing draft/task to confirm data survived. About now displays Balint, 傲天儿 and 钦澜.

On **Map**, tap **Expand map** beside Tasks/Facilities to use almost the whole screen. Zoom/pan normally. Tap **Collapse** or use Android Back to return to search and the point list; your map position is kept.

Before recording real-account reporting, have the backend owner confirm deployment of **supabase/migrations/20261201_incident_idempotency.sql** and verify an approved test account's report/photo workflow. Deployment could not be checked with the connected management account. The demo remains available; describe demo reports as local and do not claim server synchronization from them.

P2 requests **five minutes**. Prepare a new recording in portrait with readable text, Do not disturb, 1080p and microphone audio. Make a short sound test. Visit the map online first. If you are outside Narvik, show your actual GPS accurately and clearly label Demo walk as practice.

## Timed outline

| Time | Show | Explain |
| --- | --- | --- |
| 00:00–00:30 | Welcome/Today and five tabs | Arena Companion 1.0 supports Narvik volunteers from briefing to handover. Identify the volunteer-coordination domain. |
| 00:30–01:10 | Pull Today down; Tasks → progress/reopen; result panel | Pull-to-refresh really reloads data. Tasks/drafts persist; completed tasks can be reopened until a submitted result locks review. Demo result submission is local. |
| 01:10–02:15 | Map → Expand map → Locate me; permission/accuracy; Collapse → Facilities search/category; select point | Show the larger map and the phone's actual GPS/accuracy. Bold category symbols and large markers remain readable outdoors and in both themes. Text/shapes accompany colors. |
| 02:15–02:45 | Demo walk → Station; select hub; direction line and Watch arrival | Practice is explicitly labelled. The dashed line and walking time are straight-line aids. The accurate 150 m arrival reminder runs while the app is open. |
| 02:45–03:35 | Disable Wi-Fi/mobile data; change task/draft; force-stop through Android Settings; reopen | Cached information and local updates survive a real offline restart. GPS can operate offline; unvisited map tiles cannot be promised. Restore internet afterward. |
| 03:35–04:15 | Inbox/coordinator draft and You → Shift handover | Announcements, task conversations and result feedback support coordination. Handover combines remaining assignments, saved notes and pending-sync status. Preview before sharing. |
| 04:15–04:40 | Settings: appearance/outdoor markers/arrival alerts; About | Preferences are saved. Show the purpose/team/data credits. The layout also adapts to landscape or larger displays. |
| 04:40–05:00 | Today/version or device-test summary | State the verified counts from TEST_REPORT.md. Mention repository/ViewModel, StateFlow/coroutines and AtomicFile. Explain foreground-only location and real-account service dependencies. |

Only describe tests/features you actually performed. A demo does not prove live backend synchronization; if you use a real account, demonstrate pending → synchronized only after observing it. Saved test observations belong in You → Check this device and can be exported.

## Suggested narration

Use these lines with the actions above. Rehearse once and leave time for taps, scrolling and the offline restart; aim for five minutes rather than reading everything quickly.

**00:00–00:30:** “This is Arena Companion 1.0, our volunteer coordination app for Narvik 2029. It brings assignments, venue information and team communication together. Our focus is the volunteer's working day: receiving a briefing, finding the right place, completing work and handing useful information to the next shift. The five main destinations are Today, Tasks, Map, Inbox and You.”

**00:30–01:10:** “Today gives me my shift and progress, together with current Narvik weather from Open-Meteo. Pulling down requests fresh data. In Tasks I can filter assignments and update their progress. An accidental completion can be reopened. I can also attach a result description and photo; submitting a result locks the review stage. In this demonstration, demo results stay on this device.”

**01:10–02:15:** “Locate me uses the phone's own location sensors, with Android's permission request. The accuracy label helps explain how reliable the current fix is. Distances and nearest-first lists use that position. The facility symbols have stronger colors, white lettering and bold borders, with an outdoor size setting. Symbols and names also distinguish categories without relying only on color. I can search facilities, filter a category and select a point from the list or map.”

**02:15–02:45:** “Demo walk provides clearly labelled practice positions so we can rehearse the Narvik workflow from anywhere. It is separate from the phone's actual GPS. The direction line is a straight-line guide, and walking times are estimates rather than routed directions. Watching a meeting point enables an accuracy-aware arrival reminder while the app is visible.”

**02:45–03:35:** “I have now switched off Wi-Fi and mobile data. My saved shift, assignments and drafts remain available. I will change an assignment, stop the app and reopen it to show that the change was saved locally. GPS can still work offline, although new map imagery needs connectivity. Real-account task and read updates use a persistent queue; the demo remains local and does not claim server synchronization.”

**03:35–04:15:** “Inbox brings announcements, task activity and coordinator conversations together. Unfinished messages are saved as drafts. Shift handover combines outstanding assignments, completion progress and a saved note for the next volunteer. I can preview it and open Android's share chooser when I am ready. Preparing the handover also works from cached information.”

**04:15–04:40:** “Settings save the appearance, outdoor marker size and foreground arrival-alert preference. The map retains its strong category colors in both themes. About explains the app's purpose, credits the team and acknowledges its data sources. Navigation and the map layout also adapt to landscape and wider displays.”

**04:40–05:00:** “The implementation uses repositories, a ViewModel, StateFlow and coroutines, with atomic local file storage. Our test report records expected and observed results for the core workflows. The main boundaries are foreground-only location, limited offline map imagery and the existing team's backend for real accounts. This gives us a coherent volunteer workflow from briefing to handover.”

## Package after recording

Watch the full recording with sound, then copy the final MP4 to **deliverables/ArenaCompanion-P2-5min-demo.mp4**. From P2, run:

~~~powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\package.ps1 -TeamName G1
~~~

Upload the resulting **DTE_2503_26_G1_P2.zip** through the teacher's submission channel. It contains the source project, your new recording and README. The older P1 recording is preserved locally and is not automatically substituted.

For the live presentation, distribute product demonstration, implementation choices, and challenges/lessons between team members; the teacher expects everyone's participation.

Useful implementation lessons to discuss: stationary GPS fixes must still refresh location; connectivity callbacks should use their event data; and UI tests must await saving/rotation and scroll lazy lists before interacting. These were checked and corrected during the final validation.

The final patch also preserves incident retry identities, blocks form edits while sending and provides **Review saved changes** for rejected task/read updates. Describe the keep-server/retry decision if discussing synchronization. Submitted/approved task results still prevent reopening. A damaged saved snapshot is preserved behind a retry screen, rather than being silently reset.
