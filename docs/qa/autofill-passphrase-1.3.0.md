# Autofill on the passphrase fields — tested 2026-12-02 (1.3.0, brief 04 §4)

**Result: no Autofill session is ever started for BitTool Signer's passphrase fields, so no autofill service can offer
a suggestion, generate a "strong password" or offer to save one. Nothing needed fixing.**

## Why it was tested

On iOS 26 the passphrase field offered "Use Strong Password?": tapping it filled a random passphrase, opened an empty
wallet and saved the passphrase to the keychain (fixed in iOS Revision 19 with the one-time-code content type). Android
already excludes the window that hosts a secret field from Autofill (`ExcludeFromAutofill`,
`core/designsystem/.../security/Hardening.kt`: the host view is `IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS`), but
`BasicSecureTextField` reports `ContentType.Password` itself, so the exclusion had to be shown to hold on a real
autofill service.

## Set-up

- Emulator `SignerShots` (`sdk_gphone64_arm64`, Android 12 / API 31, Google Play image), `emulator-5560`.
- Autofill service: **Google** (`com.google.android.gms/.autofill.service.AutofillService`, the device default; Google
  inline suggestions enabled). No Google account is signed in, so Google would not itself offer to save or generate a
  password whatever the app did. The check is therefore made one level lower, where every service depends on it: whether
  the Android Autofill framework starts a session (sends a fill request) at all.
- `adb shell cmd autofill set log_level verbose` for the run (restored to `debug` afterwards).
- Samsung Pass and 1Password were not available (no Samsung device; installing a third-party password manager on the
  test emulator was not done). Both are ordinary autofill services and receive nothing without a session.

## Control: the method sees a session when there is one

Contacts › Create new contact, focusing the Email field: the app logged `AutofillManager: startSessionLocked(): id=…`,
system_server logged `AutofillManagerServiceImpl: startSession(): token=… ContactEditorActivity` and
`AutofillSession: … action=START_SESSION … Requesting structure for request #1` (the fill request to the service).

## BitTool Signer

`e2e` `BitToolSignerUiTests.testSlip39ImportTypesItsPassphraseOnTheKeyboard` (passes; run twice): Import › BIP39 tab
› BIP39 passphrase on › tap **BIP39 passphrase** (`PasswordKind.Passphrase`), wait until it has the focus and the
system keyboard is up, type a test text as key events (`input text`, delivered to the focused window), check every
character arrived and the field kept the focus, empty it; then the SLIP-39 tab › **Passphrase**
(`PasswordKind.Slip39Passphrase`) and **Confirm passphrase** the same way with `TREZOR`; the import completes and the
wallet is 828ECAB2. Over the whole run (the BIP39 passphrase, the SLIP-39 passphrase and its confirmation, then the
wallet password fields):

- system_server logged no `startSession`, no `AutofillSession` and no fill request at all (0 lines);
- the app's `AutofillManager` stayed in state `UNKNOWN` (`notifyValueChanged(…): ignoring on state UNKNOWN`, 11
  times), with no `startSessionLocked`;
- no Fill UI, inline suggestion, save UI or "strong password" sheet appeared (screenshot tour shot
  `en-{light,dark}-82c-import-slip39-passphrase-focused`: the focused field with the keyboard up, nothing over it);
- every secret field opened the keyboard as a password keyboard with personalised learning off (`inputType=0x81`,
  `imeOptions=0x3000005` / `0x3000006`).

Nothing changed for users, so no release-note sentence is needed.
