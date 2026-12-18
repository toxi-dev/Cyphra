# Local Android import

Use **Import bookmarks or appearance** on the welcome card or under **Menu → Settings → General** in an ordinary tab. **Choose file** opens the Android document picker. Select one local file. Review the destination profile and proposed changes. Cancel or Back leaves storage unchanged. Import saves only the reviewed data. This works independently of setup, pairing and accounts.

Files must be UTF-8 JSON or Netscape bookmark HTML, at most 128 KiB. Browser profile directories, encrypted backups and password migration are unsupported. Never select credential exports. The importer takes a temporary read grant, requests local documents only and makes no network requests. It does not open imported pages. A previously configured bookmark sync may later include new bookmarks.

## Bookmark formats

For HTML, use a standard Netscape bookmark export like [bookmarks.html](../tests/fixtures/local-import/bookmarks.html). The importer expects the Netscape bookmark doctype on the first line and balanced DL lists up to 32 levels deep. Use one complete link per line with optional DT, a quoted HREF first and a plain text label. It accepts common export metadata including quoted timestamps and icon attributes but discards them. Folder headings are flattened. The importer decodes common HTML character references once and never renders the file or loads icons. Unknown markup, scripts, nested label tags, split anchors and malformed records reject the file. If an export uses another layout, use the JSON format below.

Both formats accept up to 250 records including duplicates. They share the same validation, preview and explicit confirmation.

Use a flat array of 1–250 objects with a required URL and optional title, as in [bookmarks.json](../tests/fixtures/local-import/bookmarks.json). This is a portable interchange format. Native Firefox backup trees and Chromium profile files are outside this format.

Only HTTP and HTTPS links with dotted DNS names are accepted. URL and title limits are 2,048 and 160 UTF-16 code units. Local schemes, embedded user information, literal IPs, single-label hosts, common local suffixes and control characters are rejected. Host checks are syntactic. The importer performs no DNS lookup and cannot establish where a name will resolve later. Include only links you trust.

Preview shows counts and up to five hostnames. Existing entries and folders keep their order and titles. New links append in file order. Scheme and host case, default ports and empty root paths are normalized for duplicate comparison. The first occurrence wins. Invalid records, exceeding the store limits, or editing bookmarks during review require a new import. No existing bookmark is evicted.

## Appearance format

Use a version 1 object like [appearance.json](../tests/fixtures/local-import/appearance.json). The only top-level fields are numeric `version` and a nonempty `preferences` object. All setting values are strings. Unknown keys, duplicate fields and invalid values reject the whole file.

| Key | Accepted values |
|---|---|
| theme | system, graphite, black, light |
| accent | neutral, blue, teal, amber |
| density | compact, comfortable |
| text-scale | 90, 100, 110, 125 |
| home-layout | list, grid |
| home-alignment | start, center |
| home-bookmark-count | 4, 8, 12 |

Review lists every proposed value. Widget consent, network, protection, account, permission, update and sync settings cannot be imported.

## Qualification

Offline source checks run with `python3 tests/test_local_import_source.py`. Run `python3 tests/setup_editions.py` for the desktop fixture matrix. The source checks run the Java record pattern strings using Python’s regex engine. Neither suite executes Android Java. The following native checks remain pending. Use only disposable offline machines, empty profiles and synthetic fixtures after release activity permits native testing. Do not retain picker contents, file paths, tokens, network logs or account data.

### Android

1. On a disposable emulator with no accounts, use the HTML and three JSON fixtures in the [fixture set](../tests/fixtures/local-import/). Run Home, Public and Byte Team separately. Check Work and Personal isolation where available.
2. On welcome, open import and cancel the picker. Skip setup and reopen import through Settings. Select bookmarks.json. Expect two additions and one duplicate. Cancel review, verify no change, repeat and confirm. Check the original title, no navigation and no duplicate on repeat. Check keyboard traversal and TalkBack labels.
3. In a separate empty profile, select bookmarks.html from Settings. Expect two new bookmarks and one duplicate. Cancel, verify the list is empty, repeat and confirm. Verify “Guide & notes” and “Reader’s list” (straight apostrophe), decoded query parameters, no folder creation, no icon requests and no page loads. Reimport to check duplicates. Repeat with a script element, an unclosed anchor, 251 records and a 128 KiB plus one byte file. Verify rejection with no partial changes.
4. Cancel and then confirm appearance.json. Verify four visual changes after restart. Try reject.json and verify no partial change. Repeat with malformed UTF-8, an oversized file, unsupported schemes, denied access and a slow provider. Verify private tabs cannot start import. Observe no web requests, provider activation or account creation.
5. On an empty disposable debug test target, run the local import cases in ServicesSecurityTest. Its harness clears test storage. Leave all network test options off. Run EditionPolicyTest for each flavor and build type. The Home native smoke includes both entry points and picker cancellation.
6. The new `preview074` build type sets `PREVIEW074_DISABLE_STABLE_UPDATER` true. The default is false. Only the exact installed edition ID `org.cyphra.browser.<edition>.preview074` plus that opt-in may skip updater construction. Confirm cold launch, restore, Home and Settings, a disabled Updates row and no stable updater activity. With the flag off, the preview package must fail stable identity validation. With the flag on, stable IDs must still use strict checks. Reject foreign editions, unrelated suffixes, manifest mismatches, bad signatures and wrong APK identities. Ordinary debug handling remains separate.
7. Before subsequent integration, compare the separately staged 0.7.5 fix in its authorized release workflow. Preserve any working upstream guard, reconcile names and behavior explicitly and rerun the matrix. This checkout does not establish binary compatibility with that tree.

### Windows and Linux

On each OS and edition, start an empty temporary profile on an isolated test machine with no other browser profiles. Check Skip, reopen Settings, toggle appearance, create a group and folder, and verify provider defaults. Open the engine import wizard from Data where available. Cancel before selection. Where the engine supports bookmark files, repeat with a synthetic export and check the result after restart. Verify private refusal, Shields totals and the filter update control without contacting live providers. Windows has additional checks in tests/windows-home-native.py and tests/windows-release-native.py. Linux uses scripts/smoke-home.py and tests/appearance-native.py with live news disabled. Review existing harness prerequisites before native runs.

## Netscape HTML change record

The HTML extension to the isolated import pass changes these files.

| Artifact | Change |
|---|---|
| `android/app/src/main/java/org/cyphra/browser/LocalImport.java` | Read bounded UTF-8 once, recognize Netscape records as inert text, decode character references and share JSON link validation and duplicate accounting. |
| `android/app/src/main/java/org/cyphra/browser/MainActivity.java` | Include JSON and HTML MIME types in the existing local document picker. |
| `android/app/src/main/res/values/local_import.xml` | Explain both file types, flattening and unsupported password migration. |
| `android/app/src/androidTest/java/org/cyphra/browser/ServicesSecurityTest.java` | Add Android parser, preview, confirmation, rejection and limit cases. |
| `android/tests/native_home_edition_smoke.py` | Follow the renamed Choose file action. |
| `tests/fixtures/local-import/bookmarks.html` | Provide synthetic folder, icon metadata, entity and duplicate examples. |
| `tests/test_local_import_source.py` | Check picker wiring, shared limits and record patterns. |
| `tests/offline-updates.test.mjs` | Supply the missing string preference getter in the Settings fixture so offline updater checks can run with widgets. |
| `docs/first-run.md` and `docs/local-import.md` | Document formats, scope and qualification. |

The offline HP checks use Node 22 and Python. Some Android subprocess tests required temporary file-backed output capture and in-process Node test execution because sandbox pipes failed. Android instrumentation, SAF selection, the Android regex engine and native Windows/Linux UI were not executed. The Android instrumentation cases for exact record limits, oversized input and rejection after a valid record remain native qualification tasks. The preview guard, stable updater, manifests, release trees and external services are outside this change.
