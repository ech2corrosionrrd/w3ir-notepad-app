# W3ir Notepad Privacy Policy

**Last updated:** December 5, 2026  
**App:** W3ir Notepad (`com.w3ir.notepad`) — offline notepad for Android

## Summary

W3ir Notepad does **not collect, send, sell or share any data**. The app has no internet
permission at all: it cannot connect to any server, including the developer's. There are no
accounts, ads, analytics or trackers.

## Stored on your device

- **Notes**, tags, color labels, pins, checklists and reminders — in a local database on your phone.
- **Private notes** are stored encrypted (AES-256-GCM, key kept in the Android Keystore). Their
  text is not shown in the list, search, widget or notifications.
- **PIN** (if you set one) — only as a salted PBKDF2 hash, never as the PIN itself.
- **Settings** (theme, font, language, lock timeout, backup options) — in local app storage.
- Deleted notes stay in the in-app **Trash** for 30 days and are then erased.

Android's system cloud backup of the app is **turned off**, so your notes are not copied to any
cloud by the system.

## Files you export

The app writes files only where **you** choose, through the standard Android file picker
(Storage Access Framework). It has no general access to your storage.

- **Encrypted backup (.w3ir)** — protected with a password you set (AES-256-GCM, PBKDF2).
- **ZIP, JSON and .txt exports** — plain, unencrypted text. Private notes are left out unless you
  explicitly include them and confirm your identity.
- **Automatic backup** (off by default) — writes encrypted .w3ir copies into a folder you choose
  and keeps the last 3–20 of them.

Where those files go next (for example, if another app syncs that folder to a cloud) is up to you
and that app's privacy policy.

## Other apps the notepad hands over to

These actions happen only when you start them, and the other app's privacy policy applies:

- **Share** — sends the note's text to the app you pick (messenger, email, etc.).
- **Voice input** — opens your phone's speech recognition app. W3ir Notepad receives only the
  recognized text, never audio, and does not request the microphone permission.
- **Links, phone numbers and email addresses** in notes open your browser, dialer or email app.
- **Settings › About › Other apps by the author** opens the Google Play page of that app.

## Clipboard

Text is copied to the clipboard only when you ask. When the copied text comes from a private
note, it is marked as sensitive and cleared from the clipboard after 60 seconds.

## Permissions

- **Notifications** — to show reminders.
- **Alarms & reminders** (Android 12+) — so reminders arrive on time.
- **Run at startup** — to re-schedule reminders after a reboot.
- **Biometrics** — to unlock with your fingerprint. Android checks the fingerprint itself; the app only gets "yes" or "no".

The app does not request internet, contacts, location, camera, microphone or storage permissions.

## What we do not do

- No account required.
- No advertisements, analytics SDKs or trackers.
- No collection of personal data, device identifiers or usage statistics.

## Children

The app is not directed at children under 13 and does not collect anyone's data.

## Changes

Updates to this policy are published at the same address.

## Contact

Privacy questions: ech2corrosionrrd@gmail.com
