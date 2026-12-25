# 0.3.0 Interaction Direction

Visuals: Keep the light Material 3 workbench, blue primary action, and compact list while reducing top-level stats overhead.
Content: Place capture control and app selection at the top of the main workspace; pin search and filters; show summaries in the list; put request, response, raw data, and connection info in the side pane/drawer; keep tools in dedicated navigation and launchable from any packet.
Interaction: Fade navigation transitions; preserve existing item positions as the list updates and offer Pause Display; sync the selected row with the right-hand inspector on wide screens. Motion serves orientation, not decoration.

# 0.4.0 Domain Inspection & Multi-Format Preview

Visuals: Continue with the compact Material 3 request list and single blue primary action; show body above collapsible headers to minimize scrolling before reading payloads.
Content: Pin the domain entry and combined filter on the main list; keep Request / Response / Raw / Info tabs in detail view with auto-detected preview plus manual type override; render JSON trees, images, and structured parameter views in the body area.
Interaction: Reuse `animateItem` for list reordering; support one-tap focus or exclude domain from detail view; decouple navigation from filter state so switching tabs or rotating the screen preserves filters; export only currently matched results.

References:
- [Charles Requests & Responses](https://www.charlesproxy.com/documentation/using-charles/requests-responses/): domain structure and JSON/XML/form body views.
- [Proxyman Content Filter](https://proxyman.com/docs/basic-features/content-filter): combined domain, status, content type, method, and search scope filters.
- [HTTP Toolkit Body Cards](https://httptoolkit.com/docs/reference/view-page/#body-cards): auto-detected and manually overridden body views, clearly distinguishing raw data from decoded content.

Trade-offs in this round: Implemented multi-domain watch/exclude, subdomain boundary matching, and body inspection; excluded breakpoints, replay, proxy certificates, and response modification. Filtering only controls display and export—it does not change the Root app-capture scope.

# 0.5.0 uTap Rebrand, Mobile Streamlining & Desktop Collaboration

Visuals: Rebranded to uTap (`dev.utap`), replacing the shield icon with a signal-probe/wave icon to avoid firewall confusion; request rows add method and status color badges, latency, content-type chips, and error markers.
Content: Compressed the top area into a single high-density control card (app pill + one-tap cold restart + start/stop + status/attached-library count); promoted Copy cURL/URL and Edit & Replay to the detail top bar; added standard HAR 1.2 export and 6-digit-passcode-protected desktop Web Inspector.
Interaction: Clicking domains in Traffic ranking or apps in the list jumps directly to the filtered capture view; JSON tree supports one-tap 2-level expand and leaf-tap to copy values; ongoing notification shows live counts with quick Clear.
