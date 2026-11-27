# Notify Bridge Classic

Same idea as Notify Bridge, but over normal (classic) Bluetooth instead of Bluetooth LE, and the
e-reader pulls instead of the phone pushing.

- **Phone**: keeps notifications from the apps you choose, saved on disk, and waits.
- **E-reader**: tap **Refresh**. It connects to the paired phone, pulls everything waiting,
  confirms, and disconnects at once (no background Bluetooth activity, so it saves power).
  Received messages are saved in the list and shown as normal notifications if allowed.
  The phone deletes only what the e-reader confirmed, so a failed refresh loses nothing.

Installs next to the old app (different app id).

## Build (GitHub)

Same as before: upload everything in this folder to a **new** GitHub repository, keep
`.github/workflows/build.yml` (if the hidden `.github` folder does not upload, create the file
`.github/workflows/build.yml` on GitHub and paste in `build-workflow.yml`), open the Actions tab,
wait for the green tick, download **NotifyBridgeClassic-apk**, unzip, install on both devices.

## Set up

1. Pair the phone and e-reader once in Android's Bluetooth settings (your e-reader is probably
   already paired with the phone for internet sharing, which is enough).
2. **Phone**: open the app, choose PHONE. Step 1 notification access (on Android 13+, if the
   switch is greyed out: Settings > Apps > Notify Bridge Classic > three dots > Allow restricted
   settings). Step 2 background running. Step 3 Start. Tick the apps to keep notifications from.
3. **E-reader**: open the app, choose E-READER, tap **Choose phone**, pick your phone, tap **Refresh**.

Use **Add test notification** on the phone to check the link.

## Troubleshooting

- "Could not reach the phone": the bridge must be started on the phone (step 3), Bluetooth on
  for both, and the two must be paired. Try Refresh again; the first connection after a long idle
  can take a few seconds.
- No notifications are kept: check "Notification access: on" on the phone and that apps are ticked.
- Messages show in the list but not as pop-ups: the e-reader blocks pop-ups; the list always works.
