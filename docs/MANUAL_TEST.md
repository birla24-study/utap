# 0.3.0 Manual Acceptance Checklist

After installing the latest build over ADB, the developer finishes automated checks first, then triggers a short chime and vibration on the device through the debug reminder entry point. Chat clearly states **"needs your testing"**. Existing volume is preserved; sound may not be audible when muted or in Do Not Disturb.

## Recommended First Test: Bilibili (~3 minutes)
1. Confirm capture is stopped (stop it first if running). Tap the app selector, search `bilibili`, select it, and start capture. It should display `com.bilibili.app.in` and wait until status reaches **Capturing**.
2. If Bilibili was already in the background, swipe it away from Recents and reopen it to establish fresh connections; then pull to refresh, open a video, and return to the capture app. The list should show the bilibili icon and name with HTTP/2 requests; traffic from other apps should not appear.
3. Search `grpc.biliapi.net` or `api.bilibili.com`, and tap a record with status 200. Request and response should appear in two tabs of the same record; the HTTP/2 info tab should show connection ID, stream, and end state.
4. On the Response tab, switch between **Preview / Text / Hex / Base64**, try Find, Copy, and **Use in tools**. JSON auto-indents and gzip auto-decompresses; gRPC shows messages and Protobuf field numbers without guessing business field names.
5. Return to the list, pause display, and keep using Bilibili. The list should stay frozen while paused and catch up with new records when resumed. The eye button toggles inline summary previews on each row.
6. Stop capture and switch to another app. The selector should be locked while running; stopping does not clear records. Clear Records and Export JSON should work.

## Tools Tab (~1 minute)
- JSON format: enter `{"ok":true,"items":[1,2]}`; output should be indented.
- URL decode: enter `q=%E4%BD%A0%E5%A5%BD&x=a%2Bb`; output should decode to `你好` and a `+` sign.
- Base64 encode then decode: enter `test`, encode it, tap **Use output as input**, switch to decode; output should return `test`.
- Invalid input should show an error reason without crashing; output should be selectable and copyable.

## What to Report on Issues
- Which app and action triggered the issue; whether the list had records and what status was shown.
- Which endpoint and tab looked wrong (you may provide only the domain and path without query parameters).
- If "historical compression context missing" appears, start capture before reopening the target app and compare whether it recovers.
- Do not send Cookies, `Authorization`, `access_key`, or full private payloads.

Not currently promised: QUIC / HTTP/3, static libraries with hidden SSL symbols, separate isolated UIDs, untruncated long payloads, or continuous reception while locked on the current Xiaomi system.


# 0.4.0 New Features Pending Acceptance

1. After capturing Bilibili, open **Domains**, check domain counts, and multi-select or exclude domains; add `bilibili.com` with **Include subdomains** checked and confirm it does not match spoofed suffix domains.
2. Under **Filter**, combine JSON / gRPC, 2xx / 4xx, and GET / POST; switch tabs and rotate the screen to confirm criteria persist, and verify export contains only matching records.
3. Expand/collapse the JSON tree, verify images render properly, verify XML indentation; tap **Offline render** for HTML / SVG and confirm external resources do not load.
4. Inspect query parameters, repeated form fields, Multipart file metadata, and JSON Lines / SSE; manually override the viewer type, then switch back to auto-detect.
5. From the detail page, test **Only this domain** and **Exclude this domain** and confirm they take effect immediately upon returning to the list.

Only trigger the phone chime and invite user testing after automated checks and the device checks above pass, per `AGENTS.md`.
