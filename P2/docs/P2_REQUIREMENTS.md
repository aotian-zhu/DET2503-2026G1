# P2 requirements audit

Source: the three teacher screenshots supplied on 29 November 2026. Focus domain: **volunteer coordination**, including venue information and operational handover.

| Required area | Implementation |
| --- | --- |
| Introduction and purpose | Welcome screen explains tasks, location and team communication; About explains the event/domain. |
| Navigation | Five main destinations, nested actions/settings/about/handover, system Back, bottom bar on phones and rail on wide displays. Expand map hides the list/navigation for almost the whole screen; Collapse/Back restore the Map page without resetting its pan/zoom. |
| Consistent colors, typography and visual style | Arctic blue Material 3 theme, light/dark modes, shared cards/buttons/type scale. |
| Logo, branding and visual identity | Adaptive mountain launcher icon and consistent Narvik/Arena Companion branding. |
| Meaningful icons/visual elements | Numbered/check task circles, symbol/category facility squares, location/accuracy/arrival overlays and labels. |
| About/credits | Dedicated screen with purpose, G1, Balint, 傲天儿, 钦澜 and external credits. |
| OpenStreetMap and GPS | Interactive OSM, location permission/recovery, foreground updates, current-position and accuracy overlays. |
| Location-aware feature | Nearest tasks/facilities, distances, walking estimate, accuracy-aware arrival zone and direction guide. |
| Communication/information sharing | Announcements/read state, task conversations, task activity, task results/review feedback and shareable handover. |
| Local storage | AtomicFile snapshot and private photos; multiple entities and account-isolated drafts/caches. |
| Offline-first | Saved operations and drafts; persistent task/read outbox; account-isolated conflict review with keep-server/retry decisions; honest cached-weather/map/sync labels. |
| External integration | OSM, current Open-Meteo weather and existing course/team Supabase adapter. |
| Modern Android architecture | Compose, MVVM-style ViewModel, repository, StateFlow, coroutines and central dependency composition. |
| Testing/validation | Unit, Compose, actual Android file-store, permission/GPS/offline and P2 regression checks; actual results in TEST_REPORT.md. |
| Specific event domain | Volunteer briefing → assignment → coordination/result → shift handover. |

## Teacher's direct feedback

- Stronger map colors: fixed saturated palette in both themes, white symbols, white halo, dark border, yellow selection ring and larger outdoor markers. Automated checks validate white-symbol contrast of at least 4.5:1 for every facility color. Text and shapes accompany colors.
- Pull down to refresh: Material 3 PullToRefreshBox on the main scrollable destinations. The map's list has its own refresh container to preserve map panning. Loading and offline/failure feedback use repository state.

## Optional/suggested coverage and boundaries

- Responsive layout, dark mode, settings, navigation transitions, validation, permission recovery, offline/sync feedback and labelled accessibility controls are included.
- Custom map markers, accuracy/arrival overlays, a dashed direction preview, distance ordering and large zoom controls are included. The line is explicitly straight-line, not pedestrian routing.
- Local entities, cached app data, offline task/read updates, preferences and drafts are included using the file-system storage already established in P1. Room/DataStore are alternatives, not additional required layers.
- The final app has handover preparation/sharing, facility search/category filtering and role-specific volunteer information. These provide practical value in the chosen domain.
- Continuous updates and arrival detection use the phone's location sensors while visible. The user confirmed that no separate hardware was assigned.
- Remote Supabase contracts from the latest team commits are retained; no live schema/account changes are automatically applied.
- The 1 December teammate update adds idempotent incident reporting, permanent-rejection capture and safe startup recovery. The 1.0.1 follow-up adds actionable conflict review, clears superseded conflicts, reuses demo receipts after storage failure and explains an unavailable incident service. Live incident-migration deployment is unverified because the connected account lacks access to the team's project.
- Multiple external services and real-world weather/map data are included. AI, background geofences, push, full pedestrian routing, person tracking, additional languages and coordinator administration are not claimed.

## Final delivery

The teacher requests source project, a **five-minute demonstration** showing the sensor solution and app features, and README with setup/known issues/limitations, named DTE_2503_26_TEAMNAME_P2.zip. The packaging helper requires a new P2 video and excludes generated/developer files. All team members must participate in the final presentation; the guide covers product, implementation choices and limitations.
