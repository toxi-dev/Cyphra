## 0.9.3

- Device sync now links and merges in one explicit action using a code that already carries its HTTPS server and profile. First-device setup, last successful sync, retry, copy and hide linking code are easier to find. Android conceals sensitive clipboard previews. Work/Personal and edition boundaries, invitation authorization, encryption and local-only private data remain unchanged.

## 0.9.2

- Security engine upgrade: LibreWolf 162.0.1-1 desktop and Mozilla GeckoView 162.0.2 Android, with the original identity and overlay retained.

## 0.9.1

- Android download progress now shows measured transfer speed, estimated remaining time for known-size transfers, and a waiting-for-data indicator if no bytes arrive for five seconds. Estimates never change the request or require extra background work.

## 0.9.0
- Local, case-insensitive tab, bookmark and history search on Android, with live results and existing group/folder boundaries. No search query is stored or sent elsewhere.
- Native desktop tab-search control stays reachable when shortcut rail or Focus view hides the rail.

## 0.8.9

- Copy a website link without known marketing tracking parameters from desktop Shields or Android page/link actions. Android can also share the cleaned link using the OS share sheet.
- Original URLs, query values, ordering, fragments, and unknown parameters remain untouched. Signed/token-like addresses are declined; existing ordinary copy/share remains available.
- Cleaning is explicit and local only, with no background requests or navigation rewriting. It does not certify a link as safe or remove every tracking technique.

## 0.8.8

- Local website threat checker and list freshness status on desktop and Android.
- Avoid duplicate URL parsing on every known-domain request check; no visited-host cache.
- Both Android package namespaces remain supported.

# Changelog

## 0.7.3 — 21 October 2026

- Update the pinned desktop engine to LibreWolf 158.0.1-2 / Gecko 158.0.1, including Mozilla’s 20 October 2026 security fixes.
- Introduce the separate public Cyphra Home edition for everyday browsing. This Public edition keeps its security tools and both Work and Personal profiles.
- Refine new-tab spacing, bookmark shortcuts, browser controls and Shields across all three editions, retaining local customization, the original logo and actual blocking counters.
- Refresh the bundled authenticated Mozilla OneCRL snapshot on 18 October. Candidate Gecko 158 signature and revocation-storage checks are separate from final-package qualification.
- Retain separate Personal and Work profiles, settings, DNS choices, local protections and customization.
- Add release qualification for genuine 0.7.2-to-0.7.3 Windows migration with durable browsing data and settings.

These notes describe the prepared source. Final native qualification and publication are tracked separately in the release evidence.

## 0.7.2 — 14 October 2026

- Coordinated Graphite, Black, Light and System themes with restrained accents and original logo.
- Live toolbar density, rail/sidebar widths, bookmarks toolbar and Focus controls.
- New-tab layouts, section visibility, bookmark/headline limits and link behavior.
- Appearance controls stay reachable when the rail is hidden; changes persist independently in each profile.
- Scoped appearance reset keeps browsing data, DNS, privacy, Shield exceptions, sync and update credentials.
- Security news remains manual; customization loads no remote assets or analytics.

## 0.7.1 — 10 October 2026

- Fixed the new-tab magnifying-glass and refresh icons in XHTML.
- Native rendering checks verify SVG geometry and the existing logo.
- Added hosted Windows qualification of real install, isolated modes, anonymous GitHub checks, reinstall and uninstall.

## 0.7.0 — 10 October 2026

First separate public edition, based on the Cyphra Gecko implementation.

- Personal and Work run in separate profiles, with balanced and stronger defaults.
- Selectable System, Quad9, Cloudflare, Toxitech and custom HTTPS DNS; real resolver diagnostics.
- Quieter monochrome UI, profile switcher, Focus view, tab search and clearer real Shields details.
- Manual encrypted sync binds new vaults to the edition and mode.
- Separate anonymous GitHub updates, public release signing key and installation location.
- Verified Gecko 157.0.1 engine and authenticated offline Mozilla OneCRL snapshot.
- Preserved native browser tools, Brave-only search, local filtering and optional manual security news.
- Fixed native System DNS diagnostics and retained custom resolver labels after saving.
- Fixed Inspector/Network/Console tool selection and cleanup after page navigation.
