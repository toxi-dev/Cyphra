# Android 0.7.7 feature source (historical)

For 0.7.8 build 10, see [Setup and signed extensions](README.md#setup-and-signed-extensions).

LauncherActivity routes Home and Public to Personal and Byte Team to Work by default.
MainActivity snapshots whether the default mode's store is empty before loading
appearance. Only a fresh launch with no destination or saved tabs consumes the
welcome hint. Selecting the ordinary tab persists it before the dialog opens.
Back, Skip and a choice all leave setup available in Settings. Choosing a task
opens its existing screen. A profile already used for a link or restored session
can start setup manually. Private tabs have neither new Settings entry.

## GeckoView qualification

The lock pins org.mozilla.geckoview:geckoview:160.0.20261104181552 at
d84e7a6936554efe26097d9d9b24a0e11330e630. Engine already calls list and
ensureBuiltIn and keeps extensionsWebAPIEnabled(false). The new native path
uses [Mozilla's controller](https://mozilla.github.io/geckoview/javadoc/mozilla-central/org/mozilla/geckoview/WebExtensionController.html)
and [install prompt](https://mozilla.github.io/geckoview/javadoc/mozilla-central/org/mozilla/geckoview/WebExtensionController.PromptDelegate.html).
Gecko downloads and validates the package. Only [Dark Reader](https://addons.mozilla.org/en-US/firefox/addon/darkreader/)
4.9.137, AMO file 5370005, is offered. There is no fallback URL or update service.
Review this fixed version before release. Removal is limited to addon@darkreader.org.

The available live Javadoc covers 164. The pinned Java source archive was
unavailable here. Exact 160 compatibility remains unverified. On an Android
build host check the four-argument onInstallPromptRequest override and
three-Boolean PermissionPromptResponse against the locked dependency.
Compilation must succeed before distributing a preview.

## Qualification checklist for disposable preview installations

* For each edition launch through the launcher. Verify readiness precedes setup,
  Skip and Back persist across relaunch, and rotation and URL launch preserve tabs.
* From Settings rerun setup and cancel import. Check bookmarks and provider choices
  stay unchanged. Check private Settings and return to the ordinary session.
* Open Extensions offline and check failure handling. Online, cancel before download
  and again at the permission prompt. Reopen to confirm absence. Rotate during
  review and confirm denial. Verify wrong IDs and unsigned files are rejected
  in controller fixtures.
* Approve the listed package, verify darkening on an ordinary page and absence in
  private browsing, restart, remove and restart again. Verify bundled blocking
  throughout. These native checks have not run here.

Run the offline source checks with `node tests/android-setup-extensions.test.mjs`.
