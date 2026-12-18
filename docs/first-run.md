# First visit to Home

On desktop, a new profile opens Settings → Appearance once after normal browser startup. Private windows, an active popup or another foreground window suppress automatic opening. A profile with a previous user value for `cyphra.ready` (even false), a dismissed invitation or a locked setup preference skips automatic opening. Use the Settings gear to reopen Appearance at any time.

When you close the welcome panel in a normal window or continue into another tool, Cyphra dismisses the Home invitation for that profile. If the invitation remains available, choose **Personalize** to open Appearance or **Skip** to dismiss it. Android retains its Home invitation. Theme, accent and spacing apply immediately. Closing the panel keeps edits. Use Settings → Home on desktop or Appearance on Android for Home layout. Resetting appearance leaves the invitation dismissed.

On desktop, Tab to either button and press Enter or Space. Use arrow keys between Settings categories and Escape to close. Skip returns focus to Customize. Android uses focusable native rows and Back. Private windows and private tabs suppress the invitation. Setup never changes blocking or filter updates.

Desktop Settings → Data and Appearance offer import only when Gecko exposes its migration wizard. Select sources and items there. Available items vary by engine, OS and source. Cyphra has no separate password reader. Android accepts [user-selected Netscape HTML or JSON](local-import.md) for bookmarks and versioned JSON for appearance. Android password migration is unsupported.

## Verification limits

Run `python3 tests/setup_editions.py` for the Home, Public and Byte Team desktop fixtures. They drive the XHTML, actors, toolbar and Settings handlers with synthetic services. The wizard is a test double. No engine or profile is needed.

Windows and Linux native focus, rendering, restart persistence, wizard availability and supported item types remain unverified. For runtime qualification use isolated OS accounts with empty disposable browser profiles and synthetic bookmarks only. Check private suppression, skip across restart, preview changes and filter updates. Cancel the wizard before testing a synthetic source. Do not select real profiles or credentials.

Android native rendering, keyboard and TalkBack behavior, persistence and edition variants remain unverified. The Home emulator smoke includes Skip and a return to Home. On fresh disposable variants also check Personalize, Back, Settings → Appearance and private tabs.

## Starter organization and extensions

On desktop, choose Personalize or open Settings → Appearance. Scroll to **Organize this profile**. Change the suggested name before choosing either action. Create tab group adds one native group with a fresh Home tab. Use the tab strip to rename it or move other tabs into it. Create bookmark folder adds an empty folder to the Bookmarks Toolbar. Use Manage Bookmarks to rename, populate or remove it. These actions are independent. Closing Settings without choosing either creates nothing. Native folders follow any existing bookmark sync configuration. Setup never creates an account, pairs a device or initiates a sync.

In desktop Settings → Appearance → Extensions, **Open Add-ons Manager** opens `about:addons`. Where the desktop engine exposes enabled, signature-required installation, **Explore extensions on Mozilla Add-ons** opens the official catalog in a regular tab. Opening the catalog contacts Mozilla. The engine handles compatibility, signatures and permission prompts after you select an extension. No extension is preselected or installed by setup.

On Android use **Organize tabs and bookmarks** on the welcome card or in Settings. Each profile has two optional tab groups and two optional bookmark folders. Choose a suggestion, edit its name, select ordinary tabs or saved bookmarks and press Save. Open a collection from Tabs or Bookmarks. Those screens retain the full lists too. Reopen the editor to change membership, rename or remove a collection without deleting its contents. Android membership stays local. Private tabs are excluded. Android has no extension offer.

The desktop fixture matrix checks explicit creation, duplicate suppression, private guards, and the catalog handoff without contacting Mozilla. It does not exercise Gecko's real tab strip, Places storage, add-on policy, compatibility checks or permission prompts. Verify those in disposable Windows and Linux environments. The Android emulator smoke also checks canceling an unsaved starter. Native Android compilation, collection editing, persistence and device accessibility still need runtime verification.

## Home widgets

On desktop open **Customize Home** on a new tab or **Settings → Home**. Tab between the controls, use arrow keys to select a provider or Off, then Escape to close Settings. Settings are local to the current profile. The existing search, library and pinned sites remain separate from widgets.

Choose **Arrange toolbar bookmarks…** to reorder the Bookmarks Toolbar in the Library. Save a site there with Ctrl+D or move it into a folder to remove it from Home. **Reload pins** updates the list without reloading the page. The count shows visible sites against the selected limit of 4, 8 or 12. Private Home omits pins and Library shortcuts.

**Blocked requests** is the only widget enabled initially. It shows the local Shields total for blocked requests attributed to ordinary browsing in this profile. That includes trackers and other blocked requests, so it cannot identify individual ads. It updates when Home is shown again. An unavailable counter is distinct from a measured zero. Hiding the card leaves blocking and filter updates unchanged.

* **News** is off by default in Normal and Byte Team, where you can choose CISA, NCSC, or PortSwigger. Home does not include a preset news feed. Select one publisher and press Load news. Only the chosen feed is requested. The last successful sanitized feed stays in the profile. A failed refresh can show cached articles from that publisher with their previous timestamp. Off hides them without deleting the cache. Legacy briefing preferences do not grant provider consent.
* **Weather** requires a city or region and wttr.in. Load weather sends the entered name to that service and shows its current temperature in Celsius. No device location permission is requested. Clear the city field to forget it. Off retains the local city setting.
* **Mail** opens the selected Gmail, Outlook or Proton Mail website on click. Normal browser site sessions apply. The card does not read accounts, credentials or messages.

Private Home hides all online widgets and cached headlines, rejects provider actions and withholds ordinary browsing totals. There is no polling. Remote services receive the connection IP when contacted.

On Android use **Customize Home → Home widgets** or **Settings → Appearance**. The count is a snapshot of measured Shields requests on currently open ordinary web pages. It excludes unmeasured, closed and private tabs and avoids double-counting native protection events. Android offers tap-to-open mail and weather shortcuts. Enter a city to enable the weather shortcut and clear it to turn it off. Android does not retrieve forecasts or feeds in the background.

Run `python3 tests/setup_editions.py` and `node --test tests/home-widgets.test.mjs tests/news.test.mjs tests/appearance.test.mjs` for offline coverage. Fixtures exercise the installed handlers with synthetic services, including invalid input, zero, offline, empty, stale cache, private mode and turning providers off. Native Windows/Linux rendering, keyboard focus, live counter attribution, real endpoint compatibility and Android compilation, TalkBack and device behavior remain unverified. Use isolated synthetic environments for subsequent native qualification.

## Required Android release integration checkpoint

Preserve the separately staged Android 0.7.5 crashfix during subsequent integration. Review its changes against this source before combining them. This feature copy does not contain a verified integration of that fix. Before releasing, test cold start, restored tabs, Home, Settings and updater behavior on each edition. Only a preview whose application ID ends in `.preview074` **and** whose explicit build configuration opts out may bypass the stable updater. A suffix alone must never disable checks. Verify that production builds retain all identity, signature, version and package checks and reject mismatches. The subsequent import pass adds an isolated preview build type and a guarded startup path. See [qualification steps](local-import.md) before integrating the separate fix.
