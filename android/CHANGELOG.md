## 0.9.2

- Security engine upgrade: LibreWolf 162.0.1-1 desktop and Mozilla GeckoView 162.0.2 Android, with the original identity and overlay retained.

# Android releases

## 0.7.9 — build 11

- Avoid constructing the native Home screen twice during ordinary cold startup. Keep separate behavior for restored pages, private tabs and enabled external widgets.
- Keep the built-in ad blocker, filter-list refresh, setup and add-on permission checks unchanged.
- Keep the universal APK as the standard in-app update. The separately named ARM64 APK is an optional manual download for compatible devices.

## 0.7.8 — build 10 (pending native qualification)

- Customize style, address-bar placement and Home layout during setup. Review optional local imports and reopen setup from Settings.
- Browse Dark Reader, ClearURLs and SponsorBlock locally. Install only on request, review permissions and manage installed extensions per profile.
- Check the exact file length and SHA-256 from Mozilla before Gecko verifies the signed private-cache package. Discard temporary files after completion or cancellation.

## 0.1.2 — historical release candidate

- Update the pinned native engine to GeckoView 160.0.20261104181552 / Gecko 160.0, including Mozilla's 10 November Android release/security fixes and packaged certificate-revocation startup installation.
- Disable Remote Settings polling and reject its transport before request construction, while retaining packaged security data.
- Interrupt the abandoned content script only when its session closes, so native Home can open a fresh ordinary page promptly.
- Add the separate Cyphra Home APK with one Personal profile, system DNS by default, optional manual sync and its own installation, signing and update identities. Public and Byte Team keep both modes and their security tools.
- Refine the native new tab, toolbar, bookmark shortcuts, customization preview and Shields across all three editions, retaining the original logo and measured filtering counters.
- Explain the actual Gecko connection failure: unresolved hosts, offline connections, timeouts, TLS and proxy failures receive distinct messages. Other failures no longer get labeled as encrypted-DNS failures, and DNS settings remain unchanged.
- Profile-local Graphite, Black, Light and System themes with restrained accent choices.
- Live native appearance preview, compact/comfortable density, text scale and toolbar controls.
- Home bookmark grid/list, limits and security-reading visibility.
- Consistent palettes across native chrome, Shields, website prompts and dialogs.
- Scoped visual reset preserves browsing data, DNS, privacy, sync and update credentials.
- Attachment downloads retain the existing document and avoid requesting the download again after restart.
- Keep the active GeckoView attached during ordinary navigation, avoiding unnecessary display-surface teardown.
- Cross-host attachments preserve the live document's site exceptions and measured Shields counts; late responses cannot replace a newer page's protection context.
- A pinned, reproducible Gecko source-module overlay preserves running page timers when an app-initiated navigation becomes an attachment. General script hang protection remains enabled and verified.
- Keep live ordinary and private sessions through Android Activity recreation; retain an inert progress delegate during handoff to avoid synthetic blank-page events replacing their addresses. Wait for native initialization before requesting runtime shutdown.
- Add strict bounded-clock navigation evidence and Home's three Personal lifecycle cases; Public and Byte Team retain all six lifecycle cases. Source tests do not establish native behavior.

These notes describe the prepared source. Final APK qualification and publication are tracked separately in the release evidence. The desktop OneCRL snapshot refresh is not an Android feature.

## 0.1.1 — 11 October 2026

- Dark native Shields sheet with live counters, a readable cancellation breakdown, separate Gecko events and visible DNS settings.
- Restore the last selected ordinary tab and native Home tabs; private tabs remain excluded.
- Keep saved tabs intact when Android backgrounds Cyphra during protection startup.
- Honor safe download filenames and MIME metadata; report success only after Android publishes the file.
- Android 12 splash resources use versioned themes for Android 10/11 compatibility.
- Bind Android permission responses to the original request; reject overlaps and verify actual OS grants.
- Signed same-key APK upgrades retain existing profiles and settings.

## 0.1.0 — 11 October 2026

- Initial native Android/GeckoView Team and Public APKs, independent of desktop versions.
- Isolated Work and Personal profiles with guarded shutdown/switching, private tabs and saved ordinary tabs/bookmarks.
- Brave-only search, local security-reading links, native toolbar, downloads, permissions and local tools.
- Authenticated local filtering with actual Shields counters and persistent per-site exceptions; telemetry denial remains active.
- Browser DNS choices, strict encrypted DNS without silent fallback, verified startup privacy policy.
- Keystore-protected manual v2 bookmark sync and pinned-signature GitHub APK checks, package and certificate verification.
- GMS runtime excluded and passkeys disabled; no DRM or desktop inspector in this release.
