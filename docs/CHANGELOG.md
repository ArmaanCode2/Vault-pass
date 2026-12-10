# Vault Pass Mobile - Changelog

## [Unreleased]
*(Version 2.7.2 / Build 15, not released yet. 2.7.0 / Build 13 and 2.7.1 / Build 14 were never published; their changes ship in 2.7.2.)*

The first release since 2.6.3. It adds two-factor codes, passkeys, saving logins from autofill, LAN sync with VaultPass Desktop, optional in-app updates, an AMOLED theme and a text size setting, and changes how autofill matches websites and apps. LAN sync needs VaultPass Desktop 1.1.0 or newer, so update both apps together.

### Before you update
- **If you can't unlock VaultPass 2.6.x, do NOT uninstall it: uninstalling deletes the vault. Contact us via GitHub issues first: https://github.com/ArmaanCode2/Vault-pass/issues**
- 2.7.2 is the first build signed with the release key, so it can't install over 2.6.x: export a backup, uninstall, install 2.7.2, then restore.
- After that, updates can come from inside VaultPass. The first in-app update shows Android's confirmation. Later updates may install without it: VaultPass just closes, and you open it again to use the new version.
- Apps need to be linked once for autofill: use "Search VaultPass…" in each app.
- Biometric unlock has to be turned on again after reinstalling.

### Added
- **Reviewed sync that ends identical on both devices:** The device that starts a sync reviews every difference and chooses what happens to each entry; conflicts must be answered. The other device sees a summary and applies or declines it. Both apply the same changes and compare a fingerprint of their vaults, so a sync only reports success when the two vaults match.
- **Deletions sync:** Entries deleted on one device, including ones purged from the Recycle Bin, are deleted on the other device too.
- **Custom fields sync** with their entry.
- **Sync errors you can read:** Every failed sync shows its reason in an error dialog, and the other device is told why the sync stopped.
- **In-app updates, off by default:** Settings has "Check for updates when the app opens" and "Check now". VaultPass asks GitHub for the latest release (`api.github.com/repos/ArmaanCode2/Vault-pass/releases/latest`) and offers "Update to latest version X.Y.Z". Tapping it downloads the release asset `VaultPass.apk` and checks it: the size GitHub lists, GitHub's SHA-256 digest (a release without one is refused: "This release has no checksum, so it can't be verified"), the same package name, a higher version and the same signing key (an APK whose signer Android can't report is refused, except on Android 7-8.1, where Android's own install check still enforces the key). "Restart now" hands the file to Android's installer, which closes VaultPass while it installs. The first in-app update shows Android's dialog and then offers "Open"; later updates may install without Android's confirmation, and VaultPass just closes: open it again. "Later" keeps the verified file, and the next time the app starts it offers "Install update X.Y.Z" without downloading again. Nothing from the vault is sent.
- **"Search VaultPass…" in the autofill list:** Opens a list of your entries to pick one to fill. In an app (not a browser), VaultPass remembers the pick on this phone and offers that entry to the app directly from then on.
- **`androidapp://<package>` websites:** An entry whose website is `androidapp://` followed by an app's package name is offered to that app.
- **Appearance card:** Tapping Appearance in Settings opens a card with the theme, accent color and text size. Every choice applies to the whole app as soon as it's tapped; there's no save step, and Close only closes the card. Accent colors are circles; the selected one has a check mark.
- **AMOLED Dark Mode:** A fourth theme with a pure black background, which uses less battery on AMOLED screens. Cards, dialogs and menus stay a shade above black so their edges show.
- **Text size:** Small, Default, Large or Largest (85% to 130%), on top of the phone's own font size. The two together stop at twice the normal size. Toasts, the fingerprint prompt and the autofill list are drawn by Android and keep the phone's size.
- **Simpler score card:** The Vault and Security tabs show one card with the security score on top. On the Vault tab it holds the Total, Weak and Reused counts, which open the same pages as before; on the Security tab it holds the strength bars. Weak and Reused take their warning color only when they are above zero.
- **Two-factor codes:** In the entry editor, "2FA code (authenticator)" takes a scanned QR code or a setup key, stored in the entry with its other fields. Entry details shows the current code, its countdown and a copy button. Autofill offers the code on code boxes, including pages with one box per digit, and "Copy 2FA code after filling" (on by default) copies it when a login is filled. Removing a setup asks first.
- **Passkeys and Android's sign-in sheet (Android 14+):** VaultPass can create and use passkeys and lists passkeys and logins in Android's sign-in sheet; turn it on under Passwords, passkeys & accounts. Passkeys are ES256 (P-256) keys created on the phone, kept with their login, and synced and backed up like passwords. Using one needs the vault unlock or the phone's screen lock, and an app asks once before using a site's passkey. Entry details lists an entry's passkeys and can remove them. TXT and JSON exports contain the private keys. VaultPass Desktop keeps passkeys as custom fields but can't sign in with them yet.
- **Saving logins from autofill:** After you sign in, sign up or change a password, Android can offer "Save to VaultPass". A screen then saves a new login or updates a matching one, and two-step logins (username page, then password page) save as one login. An update always asks first. Android 8 can't open that screen, so there a new login is saved directly while the vault is unlocked, and a password update is not applied.
- **"Never save" list:** "Never save for this website" and "Never save for this app" stop the offer. Settings lists them with Remove buttons.
- **Generate strong password:** Autofill offers it on sign-up and change-password forms, following the site's rules from Apple's password-rules list when the site is on it. The login can be saved straight away, or after you sign up when Android asks.
- **Autofill history:** Password Generator keeps the last 50 generated passwords and the old passwords they replaced, encrypted with the vault key, on this phone only. It is never synced or exported, and "Clear history" empties it.
- **Suggestions in the keyboard:** On Android 11 or newer, autofill suggestions also appear as chips in the keyboard, and the dropdown has new icons.
- **Long-press to autofill:** Long-press any box and tap Autofill to get "Search VaultPass…". VaultPass then asks whether the box takes the username or the password, and doesn't link the app.
- **Chrome setup:** Chrome 135 and newer hand page forms to autofill only with "Autofill using another service" on. Settings shows that setting for each installed Chrome channel and opens the right page.
- **More websites per entry:** "Add another website" in the editor. Extra websites sync, export and count towards the custom field limit.
- **Related sites:** Using Apple's list of related sites, a login saved for one site can be suggested on another. VaultPass names the site it was saved for and asks before filling.
- **The website an app names:** An app can say which website it belongs to. Logins for that site are suggested to it, and VaultPass asks first, because any app can claim any site.
- **App signing check:** VaultPass stores an app's signing certificate the first time it fills that app and warns if a later app with the same package name is signed differently.
- **"Used in apps":** Entry details lists the apps an entry is offered to; links made on this phone can be removed there.
- **Quick Settings tile:** The "VaultPass" tile opens a search, then copies the chosen entry's username or password.
- **Unsaved changes:** Leaving the entry editor with unsaved changes now asks first.

### Changed
- **Database:** Room upgraded to Version 5. Version 3 adds a `syncId` column, filled in automatically for existing entries, and the `sync_tombstones` table. Version 4 (`MIGRATION_3_4`) only adds the `autofill_app_links` table and Version 5 (`MIGRATION_4_5`) only adds the `autofill_app_certs` table; both stay on this phone and are never synced or exported.
- **Permissions:** 2.6.3 requested none. This version requests internet, network and Wi-Fi state (LAN sync and the optional update check), the camera (scanning pairing and 2FA QR codes), and permission to install apps (in-app updates).
- **Autofill website matching:** An entry matches a web page on the exact host, or on the same registrable domain using the bundled Public Suffix List: `mail.google.com` matches an entry for `google.com`, but `a.github.io` doesn't match `b.github.io`. Page domains are trusted only from browsers on Google's privileged-apps list whose signing certificate matches that list (Chrome, Firefox, Edge, Samsung Internet, Brave, DuckDuckGo, Opera, Vivaldi and others); a domain reported by any other app is ignored. Kiwi, Cromite, Mull and Tor Browser are not on Google's list and are handled like apps. Only visible fields of the login field's own frame are filled, never fields in another site's iframe. On an `http://` page only entries saved with `http://` are suggested; picking any other entry from "Search VaultPass…" asks first. In a browser, "Search VaultPass…" shows the page's domain and asks before filling an entry for another site.
- **Autofill app matching:** Apps are offered entries linked to them through "Search VaultPass…" or an `androidapp://` website, and, after you confirm, entries for a website the app names. Entry titles, app names and package names are no longer compared, so a lookalike app can't pick up another app's login.
- **Entry lists:** The second line under an entry's title is its username, or the website's host when there is no username.
- **Debug builds** install next to the release app as `com.aistudio.vaultpass.zxqwej.debug` and are named "VaultPass Debug".
- **Networking only while syncing:** Discovery and the sync listener run only while the Sync screen is open.
- **Pairing starts on the desktop:** The phone pairs by scanning the desktop's QR code and never accepts incoming pairing requests.
- **Larger vaults:** Entries are sent in parts of about 1 MB.
- **Editor limits raised and shared with the desktop:** Title 200 characters, username 300, password 1,000, website 500, notes 20,000, custom field name 100 and value 2,000, up to 50 custom fields and 25 tags. Reaching the custom field or tag maximum now shows a message.
- **Privacy Policy** now describes LAN sync, discovery, the camera, the optional update check and autofill app links.
- **Encrypted backups (.vpex):** New backups use 300,000 key-derivation iterations instead of 100,000, and the count is saved in the file. VaultPass 2.6.x or older and VaultPass Desktop 1.1.0 or older can't open them and report an incorrect password, so update both apps before restoring a new backup on another device. Older .vpex files still import. Unlocking a backup no longer freezes the screen; a progress indicator shows while it is decrypted.
- **The accent colour reaches the whole app:** The selected tab, selected chips, entry tiles and tinted icons now follow the accent you chose. They used a fixed second colour before, which showed as a red selected tab in the dark themes. Dialogs, menus and the search view no longer fall back to a purple-grey.
- **Green and Orange are darker in the light theme** (`#00782E` and `#B74200`), so text and icons in the accent colour can be read. Text in an accent colour now has a contrast of at least 4.5:1 on the background, cards and dialogs of the Light, Dark and AMOLED themes, and so does the text on accent-coloured buttons and tiles.
- **Nothing is drawn in the pale accent any more:** The fingerprint button, the favourite star, the "Open" website link and the focus line of the entry fields were close to invisible in the light theme.
- **Strength colours don't follow the accent:** Strong is green, medium and reused are amber, weak is red, in the generator, the Security tab and the weak and reused lists. Drawn in the accent, "Strong" was red under the Red accent.
- **Field and button borders can be seen** in the light theme, and are no longer as bright as text in the dark themes.
- **Passwords in fixed-width letters, shown whole:** A revealed password or custom field in entry details, and the password field of the editor, use a fixed-width font, so l, I, 1 and O, 0 can be told apart. In entry details a long one now wraps onto further lines; it used to be cut off after one line.
- The space for the status bar and the navigation bar is applied once, not twice, on the screens inside the main app.
- **Vault tab:** The search field is always at the top of the list. Entries are listed from A to Z under "All items" (the list was by last change, under "Recently Accessed"). Each row has a copy button that copies its password without opening the entry. An empty vault offers "Add Entry", and a search without a match says so with a way to clear it. The "Welcome back" line and the "Personal" label on favourite cards (shown whatever the entry's category) are gone.
- **Top bars:** Entry details, the editor, the generator, Settings and the Recycle Bin use the same top bar as the other screens. Entry details no longer shows the app's name as its title, Settings shows its title once, and the Generator and Settings tabs have no back arrow.
- **Screen changes are short:** Tabs fade through each other and a screen opened from another slides in, in about a fifth of a second (the default was a long cross-fade). The bottom bar slides away with the screen. With "Remove animations" on in Android's settings they don't run.
- **Messages inside the app are snackbars** above the navigation bar, not toasts. Messages that showed a raw error text now say what happened in plain words (import, the file picker, turning on biometric unlock). On Android 13 and later VaultPass no longer adds its own "copied" message to Android's.
- **The first screen is drawn in your theme:** The theme, accent and text size are read before the app's first frame, also on the autofill and passkey screens; the app used to draw once in the default theme and then switch. (The blank window Android shows while the app starts still follows the phone's own light or dark setting.)
- **Entry details:** The entry's name is the title in the top bar, with favourite and edit next to it. Delete moved into the top bar's menu (it still asks first), so it is no longer a permanent button beside Edit. Tapping a row copies its value: username, password, a custom field or the 2FA code. A name too long for the top bar is shown whole at the top of the page.
- **Password generator in the editor** opens as a sheet from the bottom and shows the password it is changing. The small floating box it replaced sat over the fields below.
- **Typing above the keyboard:** The entry editor, the lock screen and vault setup end above the keyboard and scroll, so the field being typed in stays in view. (On Android 10 and older the keyboard still slides the whole screen up as before.)
- **Lock screen:** The line at the bottom reads "Encrypted on this device" (it said "End-to-End Encrypted", which describes messages between devices, not a vault kept on the phone) and can be read. The fingerprint button is labelled "Use Biometrics".
- **Vault setup:** The strength of the Master Password is shown while it is typed. Creating the vault waits for a ticked box: "I understand: if I forget this Master Password, nobody can recover my vault."
- **Settings icons** use the accent colour. A row that reports a state keeps a status colour: green for on, red for off or failed, amber for unknown.
- **Autofill suggestions** show their icon in the accent colour chosen in VaultPass, in the list Android shows inside other apps. (Chips on the keyboard keep the keyboard's own icon colour.)

### Security
- **Screenshots blocked by default:** Blocking screenshots, screen recording and the recent-apps preview was off by default in 2.6.3 and is now on. You can allow screenshots in Settings.
- **Clipboard clears after the app closes:** The clear no longer depends on VaultPass staying open: it runs on time even if the app was closed in between.
- **"Pwned Check" removed:** Password Generator showed "Pwned Check: Clear" without checking anything, so it is gone.
- **Sync protocol v2:** Each connection starts with a P-256 key exchange authenticated by the pairing key, and every message is encrypted with AES-256-GCM using a key and a counter per direction. A replayed, reordered or altered message ends the connection.
- **The QR code's secret never goes over the network**, and pairing keys are stored encrypted with the vault key. Pairings from the old protocol, whose keys were sent and stored in plain text, are deleted.
- **Discovery beacons carry no device name or ID**, and a recorded beacon can't redirect a device to another address.
- **One sync connection at a time:** Other devices are turned away while a sync is in progress.
- **Release signing:** Release builds must be signed with the release key. Packaging the APK (`assembleRelease`) or the bundle (`bundleRelease`) fails without a key, with the Android debug key, or with a key whose fingerprint differs from the pinned `vaultpass.releaseCertSha256`, and a rejected APK or bundle is deleted.
- **Entry lists never show a secret:** With an empty username, the list could show the entry's password or a custom field value as the second line. It now shows the website's host or nothing.
- **Updates are verified before install:** A download that fails the size, checksum, package, version or signer check is deleted, and only HTTPS addresses are used for the update check, the download and every redirect.
- **Autofill unlock answers only the app that asked:** The "Tap to unlock VaultPass" screen now checks that the form it is given belongs to the app the request came from. An app could have re-sent the unlock request with a forged form naming a browser and another site, and received that site's logins while the vault was open.
- **Nothing you type in the editor is kept by Android:** The entry editor, vault setup and the autofill save and generate screens kept passwords, the 2FA key and other fields in the saved screen state, which Android holds after the vault locks. They now stay in the app's memory only. A rotation still keeps what you typed; if Android ends the app, an unsaved edit is gone.
- **Apps whose signature can't be read are asked about first:** Such an app got a login matched by an `androidapp://` website without the first-use question.
- **A two-factor suggestion is checked again when used:** It no longer fills an entry that was unlinked from the app, or whose website changed, after the suggestion was shown.
- **Sync connections can't be held open:** A device on the network could keep the single incoming connection busy by sending a first message very slowly. The whole handshake now has 10 seconds, and a first message longer than 4,096 bytes is refused unread.
- The key handed over by the fingerprint prompt is wiped from memory once the vault is open.

### Fixed
- Finishing a sync with nothing to change now records the sync time and disconnects.
- Synced or imported entries longer than the old editor limits can be edited and saved.
- **Lockout after a reboot:** A failed-unlock cooldown could last far longer than intended after the phone restarted. The remaining time is now always between zero and the cooldown (at most 15 minutes); after a reboot the cooldown starts again from the boot.
- **Upgrading very old vaults:** Unlocking a vault from an early version that still used the old key format could report success without unlocking, and entries could fail to migrate. VaultPass now reads every entry with the old keys first and migrates those it can read in one transaction. Entries it can't read are left unchanged and shown as "Decryption Failed". If no entry can be read, nothing is changed and the lock screen says so.
- **Setup never replaces an existing vault:** If vault data exists but its settings can't be read, VaultPass shows "Vault can't be opened" with a retry instead of offering to create a new vault, and setup refuses to run over an existing vault.
- **Autofill unlock chip:** "Tap to unlock VaultPass" is attached to the detected username and password fields, so it appears when one of them is focused.
- **Deleted entries stay deleted:** Deleting an entry from the editor returned to its details page, and saving from there took it out of the Recycle Bin again. Deleting now returns past the details page, entries in the Recycle Bin can't be opened or edited, and an edit never moves an entry into or out of the Recycle Bin. Delete on the details page now asks first, the star there marks the entry as a favorite (and syncs), and "Open" opens the website in the browser (only http and https addresses). An entry deleted while its editor was opening says so instead of showing an empty form.
- **Rotating keeps your edits:** Rotating the phone (or another configuration change, such as switching to dark mode) while editing an entry reloaded it from the vault and threw away the changes, and with auto-lock set to "Immediately" it locked the vault. Both are fixed, and rotating while an entry is being saved no longer leaves the Save button stuck.
- **Auto-lock while choosing a file:** Opening the import or export file picker turned auto-lock off until the picker closed, so pressing Home from it left the vault unlocked. The vault now locks after your auto-lock time or 5 minutes, whichever is longer, counted from when the picker opened ("Never" still never locks). With "Immediately", this leaves the vault open for up to 5 minutes while a picker is open, for autofill and LAN sync too; a file picked after the vault locked is not read or written, and VaultPass says so.
- **Search key:** The keyboard's Search key cleared the search and closed it. It now keeps the results and hides the keyboard.
- **Backup password typed twice:** A secure export asks for its password twice and only exports when both match and are at least 8 characters. The export and import password fields are hidden until shown and use a password keyboard. Cancelling the import dialog forgets the password and the chosen file, so the next import doesn't show it. After saving an export, VaultPass reads the file back: one that differs from what was written is reported as damaged ("export again"), one that still holds old data after the export says to export to a new file, and one that can't be read back is reported as not checked. Results with a note (entries left out, file not checked) now show in a dialog, since a toast cut them off. Locking VaultPass closes both password dialogs.
- **Navigation bar icons:** They follow the app's theme instead of the phone's, so they stay readable when the two differ, for example Dark Mode on a phone set to light mode.
- **Locking no longer loses an entry you were writing:** After unlocking, VaultPass returns to the screen you were on, with what you typed.
- **Security score with a passkey-only login:** The score card stayed on "Analyzing..." once the vault held a login with only a passkey. The score and counts now follow the vault directly, so they are also right after a sync or after autofill updates a password.
- **"Hide passwords by default" works:** With it off, entry details and the editor show the password without a tap.
- Unlock with an empty field is no longer a failed attempt, and the button stays off until something is typed.
- The lock screen no longer flashes while a new vault is created, and "Your vault is empty" no longer flashes after unlocking.
- Rotating the phone no longer cancels a running sync, and the back gesture on the sync review asks before leaving instead of reopening it.
- Tapping Save twice no longer adds an entry twice, and tapping a back arrow twice no longer leaves a blank screen.
- **Import:** A file that is no VaultPass export (an empty file, a photo) is refused at once instead of asking for a backup password. Files over 16 MB are refused, and large imports no longer freeze the screen.
- Entries that can't be decrypted are no longer counted as "missing password".

## [2.6.3] - Current Release
*(Published as v2.6.3 / Build 12)*

### Added
- **Password generator in the editor:** A small popup in the add and edit entry screens generates a password without leaving the form.

### Changed
- **Privacy Policy** updated.

### Fixed
- Bug fixes.

## [2.6.2]
*(Version 2.6.2 / Build 10)*

### Added
- **Recycle Bin (Soft Delete):** Deleted passwords are now moved to a secure Recycle Bin and are automatically purged after 7 days to prevent accidental data loss.
- **Advanced Autofill Heuristics:** Improved Autofill framework integration with fuzzy native app matching (Application Label vs Vault Title) and intelligent DOM traversal to bypass restrictive web forms.
- **Privacy Policy:** Added a Privacy Policy link directly to the biometric Lock Screen.
- **Multi-Format Export/Import:** Added support for importing and exporting data in `.json`, `.txt`, and encrypted `.vpex` formats with a cascading fallback parser.
- **Dynamic Theming:** Deep integration with Material 3 dynamic color tokens (`surfaceVariant`) to ensure WCAG contrast compliance across custom accent colors.

### Changed
- **Database Migration:** Room Database upgraded to Version 2 (introduced `isDeleted` and `deletedAt` columns for Recycle Bin support).
- **Security Center Routing:** Tapping a dashboard security stat card now navigates directly into dedicated Security Center sub-routes, deprecating the legacy main-list filter behavior.
- **Auto-Lock Overrides:** Introduced the `isPerformingSystemOperation` exemption flag to temporarily bypass the Auto-Lock system while Android OS overlays (like the Import/Export file picker) are active.

### Security
- **KDF Architecture Upgrade:** Transitioned to PBKDF2-HMAC-SHA256 with 300,000 iterations for Master Password derivation.
- **Brute-Force Protection:** Implemented exponential cooldown thresholds (30s, 60s, 5m, 15m) triggered at 5, 10, 15, and 20+ failed authentication attempts. Tracking metrics are stored securely in DataStore.
- **Constant-Time Verification:** Upgraded the Master Password verification flow to utilize constant-time `MessageDigest.isEqual()` to mitigate timing side-channel attacks.
- **Biometric Enforcement:** Hardened the Android KeyStore integration to ensure biometric DEK wrapping keys are permanently invalidated if the user modifies device-level fingerprint enrollments.

## [1.0.0] - Initial Release
*(Historical Baseline)*

### Added
- Core Vault CRUD operations.
- Initial AES-GCM-256 Software DEK architecture.
- Base Android Autofill integration.
- Light/Dark mode support.
