/* MPL-2.0. Installed browser chrome only; no website-facing bridge. */
'use strict';
var CyphraSettings = (() => {
  const HTML = 'http://www.w3.org/1999/xhtml';
  function install(win) {
    const doc = win.document;
    const edition = win.CyphraEdition || {};
    const everyday = edition.id === 'home';
    const { Privacy: CyphraPrivacy } = ChromeUtils.importESModule('resource://cyphra/modules/privacy.sys.mjs');
    const { Appearance, APPEARANCE_PREFERENCES } = ChromeUtils.importESModule('resource://cyphra/modules/appearance.sys.mjs');
    const element = (tag, attrs = {}, text = '') => {
      const node = doc.createElementNS(HTML, tag);
      for (const [key, value] of Object.entries(attrs)) node.setAttribute(key, value);
      node.textContent = text;
      return node;
    };
    const panel = doc.createXULElement('panel');
    panel.id = 'cyphra-settings-panel';
    panel.setAttribute('type', 'arrow');
    panel.setAttribute('role', 'dialog');
    panel.setAttribute('aria-label', 'Cyphra settings');
    doc.getElementById('mainPopupSet').appendChild(panel);
    const content = element('section', { id: 'cyphra-settings-content' });
    panel.append(content);
    const header = element('header', { class: 'cyphra-settings-header' });
    const heading = element('div');
    const title = element('h2', { id: 'cyphra-settings-title', tabindex: '-1' }, 'Settings');
    heading.append(title);
    const context = element('p', { class: 'cyphra-settings-context' });
    heading.append(context);
    const close = element('button', { type: 'button', class: 'cyphra-settings-close', 'aria-label': 'Close settings', title: 'Close settings' }, '×');
    close.addEventListener('click', () => { closeSettings(); });
    header.append(heading, close); content.append(header);
    const layout = element('div', { class: 'cyphra-settings-layout' });
    const tabs = element('nav', { class: 'cyphra-settings-tabs', role: 'tablist', 'aria-orientation': 'vertical', 'aria-label': 'Settings category' });
    const narrow = win.matchMedia?.('(max-width: 520px)');
    const orient = () => tabs.setAttribute('aria-orientation', narrow?.matches ? 'horizontal' : 'vertical');
    orient();
    narrow?.addEventListener?.('change', orient);
    const pages = element('div', { class: 'cyphra-settings-pages' });
    layout.append(tabs, pages); content.append(layout);
    const status = element('p', { id: 'cyphra-settings-status', role: 'status', 'aria-live': 'polite' });
    const footer = element('footer', { class: 'cyphra-settings-footer' });
    footer.append(status); content.append(footer);
    const groups = [], actions = [], preferenceControls = [];
    let anchor, busy = false, panelGeneration = 0;
    const isPrivate = () => !!win.gBrowser.selectedBrowser.browsingContext.originAttributes.privateBrowsingId;
    const field = (parent, label, attrs, tag = 'input') => {
      const row = element('label', { class: 'cyphra-setting-field' }, label);
      const input = element(tag, attrs);
      row.append(input); parent.append(row); return input;
    };
    const button = (parent, label, action) => {
      const node = element('button', { type: 'button' }, label);
      node.addEventListener('click', () => Promise.resolve().then(action).catch(error => { status.textContent = error.message || String(error); }));
      parent.append(node); actions.push(node); return node;
    };
    const actionRow = parent => {
      const row = element('div', { class: 'cyphra-setting-actions' }); parent.append(row); return row;
    };
    function choose(entry, focus = false) {
      for (const group of groups) {
        const active = group === entry;
        group.item.hidden = !active;
        group.tab.setAttribute('aria-selected', String(active));
        group.tab.tabIndex = active ? 0 : -1;
      }
      pages.scrollTop = 0;
      status.textContent = '';
      if (focus) entry.tab.focus();
      if (narrow?.matches && panel.state === 'open') entry.tab.scrollIntoView?.({ block: 'nearest', inline: 'nearest' });
    }
    // Short, labeled controls remain navigable at small window widths.
    const icons = {
      appearance: 'M3 4h18v13H3z M9 21h6m-3-4v4M3 8h18',
      general: 'M4 6h6m5 0h5M4 18h3m5 0h8M10 4h5v4h-5zM7 16h5v4H7z',
      home: 'M3 11l9-8 9 8M5 10v11h5v-7h4v7h5V10',
      data: 'M4 6a8 3 0 1 0 16 0 8 3 0 1 0-16 0v12c0 4 16 4 16 0V6M4 12c0 4 16 4 16 0',
      privacy: 'M12 3 4 6v5c0 5 4 8 8 10 4-2 8-5 8-10V6zM9 12l2 2 4-5',
      dns: 'M3 12a9 9 0 1 0 18 0 9 9 0 1 0-18 0h18M12 3q-7 9 0 18 7-9 0-18',
      'device-sync': 'M4 10a8 8 0 0 1 14-3l2 2M20 4v5h-5M20 14a8 8 0 0 1-14 3l-2-2M4 20v-5h5',
      updates: 'M12 3v12m-5-5 5 5 5-5M4 16v4h16v-4',
    };
    const group = title => {
      const key = title.toLowerCase().replace(/[^a-z]+/g, '-');
      const item = element('fieldset', { id: 'cyphra-settings-' + key, role: 'tabpanel', 'aria-labelledby': 'cyphra-settings-tab-' + key });
      const tab = element('button', { type: 'button', role: 'tab', id: 'cyphra-settings-tab-' + key, 'aria-controls': item.id }, title);
      const icon = doc.createElementNS('http://www.w3.org/2000/svg', 'svg');
      icon.setAttribute('viewBox', '0 0 24 24');
      icon.setAttribute('aria-hidden', 'true');
      const path = doc.createElementNS('http://www.w3.org/2000/svg', 'path');
      path.setAttribute('d', icons[key]);
      icon.append(path);
      tab.append(icon);
      const entry = { item, tab };
      tab.addEventListener('click', () => choose(entry));
      item.hidden = groups.length !== 0;
      groups.push(entry); tabs.append(tab);
      item.append(element('legend', {}, title)); pages.append(item);
      choose(groups[0]); return item;
    };
    tabs.addEventListener('keydown', event => {
      const current = groups.findIndex(group => group.tab === doc.activeElement);
      if (current < 0) return;
      let next;
      if (event.key === 'ArrowDown' || event.key === 'ArrowRight') next = (current + 1) % groups.length;
      else if (event.key === 'ArrowUp' || event.key === 'ArrowLeft') next = (current + groups.length - 1) % groups.length;
      else if (event.key === 'Home') next = 0;
      else if (event.key === 'End') next = groups.length - 1;
      else return;
      event.preventDefault(); choose(groups[next], true);
    });
    const checkbox = (parent, label, pref, inverted = false) => {
      const row = element('label', { class: 'cyphra-setting-check' });
      const input = element('input', { type: 'checkbox' });
      row.append(input, element('span', {}, label)); parent.append(row);
      input.addEventListener('change', () => {
        try { Services.prefs.setBoolPref(pref, inverted ? !input.checked : input.checked); }
        catch (error) { status.textContent = error.message || String(error); }
      });
      preferenceControls.push(() => {
        input.checked = inverted ? !Services.prefs.getBoolPref(pref, false) : Services.prefs.getBoolPref(pref, false);
        input.disabled = Services.prefs.prefIsLocked(pref);
      });
    };
    const appearanceControls = [];
    const appearanceState = () => Appearance.read(win.matchMedia('(prefers-color-scheme: dark)').matches);
    const saveAppearance = (key, value) => {
      try { Appearance.set(key, value); Services.prefs.savePrefFile(null); status.textContent = 'Appearance saved for this profile.'; }
      catch (error) { status.textContent = error.message || String(error); }
      refreshAppearance();
    };
    const appearanceSelect = (parent, label, key, values) => {
      const input = field(parent, label, { id: 'cyphra-appearance-' + key }, 'select');
      for (const [value, title] of values) input.append(element('option', { value }, title));
      const definition = APPEARANCE_PREFERENCES[key];
      input.addEventListener('change', () => saveAppearance(key, definition.type === 'integer' ? Number(input.value) : input.value));
      appearanceControls.push(state => { input.value = String(state[key]); input.disabled = Services.prefs.prefIsLocked(definition.pref); });
      return input;
    };
    const appearanceCheck = (parent, label, key) => {
      const row = element('label', { class: 'cyphra-setting-check' });
      const input = element('input', { type: 'checkbox', id: 'cyphra-appearance-' + key });
      row.append(input, element('span', {}, label)); parent.append(row);
      input.addEventListener('change', () => saveAppearance(key, input.checked));
      appearanceControls.push(state => { input.checked = state[key]; input.disabled = Services.prefs.prefIsLocked(APPEARANCE_PREFERENCES[key].pref); });
    };
    function refreshAppearance() {
      const state = appearanceState();
      for (const apply of appearanceControls) apply(state);
    }
    const appearance = group('Appearance');
    const reopen = element('button', { type: 'button', id: 'cyphra-reopen-setup' }, 'Open welcome setup');
    reopen.addEventListener('click', () => {
      panel.addEventListener('popuphidden', () => win.CyphraSettings.open(anchor, 'setup'), { once: true });
      panel.hidePopup();
    });
    // Step markers delimit the same controls used in ordinary Settings.
    const steps = [];
    const section = label => {
      const node = element('h3', { class: 'cyphra-setup-section' }, label);
      steps.push(node);
      appearance.append(node);
    };
    appearance.append(reopen);
    section('Choose your colors');
    const transfer = element('div', { class: 'cyphra-transfer' });
    if (win.PlacesCommandHook?.showPlacesOrganizer) {
      const library = button(transfer, 'Open bookmark backups…', () => {
        if (isPrivate()) return;
        panel.hidePopup();
        win.PlacesCommandHook.showPlacesOrganizer('AllBookmarks');
      });
      library.id = 'cyphra-backups';
      preferenceControls.push(() => { library.disabled = busy || isPrivate(); });
      transfer.append(element('p', { class: 'cyphra-setting-hint' },
        'In the Library, choose Import and Backup → Restore. Restoring a backup replaces current bookmarks.'));
    }
    appearance.append(element('h3', {}, 'Theme'));
    const themes = element('div', { class: 'cyphra-theme-choices', role: 'group', 'aria-label': 'Browser theme' });
    for (const [value, title, description] of [
      ['graphite', 'Graphite', 'Soft dark'], ['black', 'Black', 'Deep black'],
      ['light', 'Light', 'Soft white'], ['system', 'System', 'Match device'],
    ]) {
      const choice = element('button', { type: 'button', class: 'cyphra-theme-choice', 'data-theme': value, id: 'cyphra-theme-' + value, 'aria-pressed': 'false' });
      const preview = element('span', { class: 'cyphra-theme-preview', 'aria-hidden': 'true', 'data-preview-theme': value });
      const bar = element('span', { class: 'cyphra-theme-preview-bar' });
      bar.append(element('span'), element('span'));
      const page = element('span', { class: 'cyphra-theme-preview-page' });
      page.append(element('span', { class: 'cyphra-theme-preview-search' }), element('span', { class: 'cyphra-theme-preview-lines' }));
      preview.append(bar, page);
      choice.append(preview, element('strong', {}, title), element('span', { class: 'cyphra-theme-description' }, description));
      choice.addEventListener('click', () => saveAppearance('theme', value));
      appearanceControls.push(state => {
        choice.setAttribute('aria-pressed', String(state.theme === value));
        choice.disabled = Services.prefs.prefIsLocked(APPEARANCE_PREFERENCES.theme.pref);
        if (value === 'system') preview.setAttribute('data-preview-theme', state.resolvedTheme === 'black' ? 'graphite' : state.resolvedTheme);
      });
      themes.append(choice);
    }
    appearance.append(themes, element('h3', {}, 'Accent'));
    const accents = element('div', { class: 'cyphra-accent-choices', role: 'group', 'aria-label': 'Accent color' });
    for (const [value, title] of [['slate','Slate'], ['blue','Blue'], ['teal','Teal'], ['amber','Amber'], ['rose','Rose']]) {
      const choice = element('button', { type: 'button', 'data-accent': value, 'aria-pressed': 'false' });
      choice.append(element('span', { class: 'cyphra-accent-swatch', 'aria-hidden': 'true' }), element('span', {}, title));
      choice.addEventListener('click', () => saveAppearance('accent', value));
      appearanceControls.push(state => {
        choice.setAttribute('aria-pressed', String(state.accent === value));
        choice.disabled = Services.prefs.prefIsLocked(APPEARANCE_PREFERENCES.accent.pref);
      });
      accents.append(choice);
    }
    appearance.append(accents, transfer);
    section('Shortcuts and layout');
    const layoutTitle = element('h3', {}, 'Layout');
    appearance.append(layoutTitle);
    const layoutControls = element('div', { class: 'cyphra-setting-grid' }); appearance.append(layoutControls);
    appearanceSelect(layoutControls, 'Toolbar density', 'density', [['1','Compact'], ['0','Comfortable'], ['2','Touch']]);
    appearanceSelect(layoutControls, everyday ? 'Shortcut rail width' : 'Tool rail width', 'railWidth', [['36','Slim · 36 px'], ['39','Standard · 39 px'], ['46','Roomy · 46 px']]);
    appearanceSelect(layoutControls, 'Bookmarks sidebar starting width', 'sidebarWidth', [['200','Narrow · 200 px'], ['260','Standard · 260 px'], ['320','Wide · 320 px'], ['380','Extra wide · 380 px']]);
    appearanceSelect(layoutControls, 'Bookmarks toolbar', 'bookmarksToolbar', [['never','Hidden'], ['newtab','New tabs only'], ['always','Always visible']]);
    appearanceCheck(appearance, everyday ? 'Show browser shortcuts' : 'Show the tool rail', 'showRail');
    appearanceCheck(appearance, 'Focus view — hide the rail and bookmarks toolbar', 'focus');
    appearance.append(element('p', { class: 'cyphra-setting-hint' }, everyday ? 'Drag the bookmarks sidebar divider to resize it. Settings remain available in the toolbar.' : 'You can still drag the bookmarks sidebar divider. Settings and Tools remain available when the rail is hidden.'));
    button(appearance, 'Reset appearance and new-tab layout', () => { Appearance.reset(); Services.prefs.savePrefFile(null); refreshAppearance(); status.textContent = 'Appearance and new-tab layout reset. Bookmarks and privacy settings are kept.'; }).id = 'cyphra-reset-appearance';
    const organize = {
      title: 'Organize this profile',
      name: 'Starter name',
      group: 'Create tab group',
      folder: 'Create bookmark folder',
      groupHint: 'Start with one new Home tab. Edit the group on the tab strip.',
      folderHint: 'Add an empty folder to the Bookmarks Toolbar. Edit it in Manage Bookmarks. Existing bookmark sync settings apply.',
      groupDone: 'Tab group created.',
      folderDone: 'Folder created on the Bookmarks Toolbar.',
      invalid: 'Enter a name of up to 60 characters.',
      duplicate: 'That name is already in use here.',
      failed: 'Could not create this item.',
      extensions: 'Explore extensions on Mozilla Add-ons',
      consent: 'Opens Mozilla’s catalog of signed extensions. Choose a compatible extension there and review permissions before installing.',
    };
    const browser = win.gBrowser;
    const canGroup = typeof browser.addTabGroup === 'function' && typeof browser.addTrustedTab === 'function'
      && Services.prefs.getBoolPref('browser.tabs.groups.enabled', true);
    let places, addons;
    try { places = ChromeUtils.importESModule('resource://gre/modules/PlacesUtils.sys.mjs').PlacesUtils.bookmarks; } catch {}
    try { addons = ChromeUtils.importESModule('resource://gre/modules/AddonManager.sys.mjs').AddonManager; } catch {}
    const localAction = (row, label, id, action) => {
      const control = button(row, label, async () => {
        if (isPrivate() || control.disabled) return;
        control.disabled = true;
        try { await action(); }
        catch { status.textContent = organize.failed; }
        finally { control.disabled = busy || isPrivate(); }
      });
      control.id = id;
      preferenceControls.push(() => { control.disabled = busy || isPrivate(); });
    };
    section('Organize');
    if (canGroup || places?.insert) {
      appearance.append(element('h3', {}, organize.title));
      const starter = field(appearance, organize.name, { id: 'cyphra-starter-name', maxlength: 60, type: 'text' });
      starter.value = everyday ? 'Reading' : edition.public ? 'Projects' : 'Research';
      const named = action => () => {
        const name = starter.value.trim();
        if (!name || name.length > 60) { starter.focus(); status.textContent = organize.invalid; return; }
        return action(name);
      };
      const row = actionRow(appearance);
      if (canGroup) localAction(row, organize.group, 'cyphra-create-group', named(name => {
        if (Array.from(browser.tabGroups || []).some(group => group.label === name)) {
          status.textContent = organize.duplicate; return;
        }
        const tab = browser.addTrustedTab('resource://cyphra-home/newtab.xhtml', {});
        try {
          const created = browser.addTabGroup([tab], { label: name, color: 'blue' });
          created.label = name;
        } catch (error) {
          browser.removeTab(tab, { animate: false });
          throw error;
        }
        status.textContent = organize.groupDone;
      }));
      if (places?.insert) localAction(row, organize.folder, 'cyphra-create-folder', named(async name => {
        let exists = false;
        await places.fetch({ parentGuid: places.toolbarGuid }, entry => {
          if (entry.type === places.TYPE_FOLDER && entry.title === name) exists = true;
        });
        if (exists) { status.textContent = organize.duplicate; return; }
        if (isPrivate() || win.closed) return;
        await places.insert({ parentGuid: places.toolbarGuid, type: places.TYPE_FOLDER, title: name });
        status.textContent = organize.folderDone;
      }));
      appearance.append(element('p', { class: 'cyphra-setting-hint' },
        [canGroup && organize.groupHint, places?.insert && organize.folderHint].filter(Boolean).join(' ')));
    }
    appearance.append(element('h3', {}, 'Extensions'));
    localAction(appearance, 'Open Add-ons Manager', 'cyphra-addons-manager', () => {
      panel.hidePopup();
      win.openTrustedLinkIn('about:addons', 'tab');
    });
    const extensionsEnabled = () => Services.prefs.getBoolPref('xpinstall.signatures.required', false)
      && Services.prefs.getBoolPref('xpinstall.enabled', true)
      && addons?.isInstallEnabled?.('application/x-xpinstall');
    if (win.openWebLinkIn && extensionsEnabled()) {
      localAction(appearance, organize.extensions, 'cyphra-browse-extensions', () => {
        if (!extensionsEnabled()) return;
        panel.hidePopup();
        win.openWebLinkIn('https://addons.mozilla.org/firefox/extensions/', 'tab');
      });
      appearance.append(element('p', { class: 'cyphra-setting-hint' }, organize.consent));
      const bitwardenId = '{446900e4-71c2-419f-a6a7-df9c091e268b}';
      const bitwardenURL = 'https://addons.mozilla.org/firefox/addon/bitwarden-password-manager/';
      appearance.append(element('h3', {}, 'Passwords · Bitwarden'));
      appearance.append(element('p', { class: 'cyphra-setting-hint' },
        'Optional password manager by Bitwarden Inc. Sign into your own encrypted vault, fill matching logins, and approve new or updated passwords. Cyphra never asks for your master password.'));
      const vaultState = element('p', { id: 'cyphra-bitwarden-status', class: 'cyphra-setting-hint', role: 'status' },
        'Check the Add-ons Manager for installation status.');
      appearance.append(vaultState);
      // A local AddonManager lookup reveals installation state, not vault contents.
      // No add-on metadata is fetched remotely until an explicit user click.
      const refreshBitwarden = async () => {
        if (isPrivate()) { vaultState.textContent = 'Manage extensions in a standard window.'; return; }
        const generation = panelGeneration;
        try {
          if (!addons.getAddonByID) return;
          const addon = await addons.getAddonByID(bitwardenId);
          if (win.closed || isPrivate() || generation !== panelGeneration) return;
          if (!addon) vaultState.textContent = 'Not installed · optional';
          else if (addon.id !== bitwardenId || addon.type !== 'extension' ||
            ![addons.SIGNEDSTATE_SIGNED, addons.SIGNEDSTATE_PRIVILEGED].filter(Number.isInteger).includes(addon.signedState))
            vaultState.textContent = 'Installation could not be verified. Review in Add-ons Manager.';
          else vaultState.textContent = addon.isActive ? 'Installed · enabled' : 'Installed · disabled';
        } catch { vaultState.textContent = 'Check the Add-ons Manager for installation status.'; }
      };
      panel.addEventListener('popupshown', event => { if (event.target === panel) void refreshBitwarden(); });
      localAction(appearance, 'Get Bitwarden from Mozilla', 'cyphra-bitwarden-install', () => {
        // Mozilla's real Add to Firefox flow enforces the signature,
        // compatibility and permission confirmation. Never force-install.
        if (!extensionsEnabled()) return;
        panel.hidePopup();
        win.openWebLinkIn(bitwardenURL, 'tab');
      });
      localAction(appearance, 'Manage Bitwarden', 'cyphra-bitwarden-manage', () => {
        panel.hidePopup();
        win.openTrustedLinkIn('about:addons', 'tab');
      });
      appearance.append(element('p', { class: 'cyphra-setting-hint' },
        'Once installed, open Bitwarden from the browser’s Extensions toolbar and pin it if you like. Review permissions and keep private-window access off unless you need it. In Add-ons Manager, use Check for Updates to keep it current.'));
      localAction(appearance, 'Browser password settings', 'cyphra-bitwarden-password-settings', () => {
        panel.hidePopup();
        win.openTrustedLinkIn('about:preferences#privacy', 'tab');
      });
      appearance.append(element('p', { class: 'cyphra-setting-hint' },
        'With Bitwarden enabled, turn off Ask to save passwords in browser settings to avoid duplicate prompts. Existing saved passwords are not deleted. Re-enable browser saving if you later remove Bitwarden.'));
    }
    const general = group('General');
    general.append(element('p', {}, 'Download behavior and the remaining browser controls for this profile.'));
    checkbox(general, 'Ask where to save downloads', 'browser.download.useDownloadDir', true);
    button(general, 'All browser settings', () => { panel.hidePopup(); win.openPreferences(); });
    const home = group('Home');
    const studioSlot = element('div'); home.append(studioSlot);
    // One-time choices only. Never persist a preset or infer one on upgrade.
    const presets = new Map([
      ['Balanced', { homeLayout: 'balanced', spacing: 'standard', pinStyle: 'cards' }],
      ['Focused', { homeLayout: 'focused', spacing: 'airy', pinStyle: 'list' }],
      ['Dashboard', { homeLayout: 'wide', spacing: 'compact', pinStyle: 'tiles' }],
    ]);
    const strip = element('div', { class: 'cyphra-home-presets' });
    home.append(strip);
    const preset = field(strip, 'Home layout preset', {
      id: 'cyphra-home-preset', 'aria-describedby': 'cyphra-preset-details',
    }, 'select');
    preset.append(element('option', { value: '' }, 'Choose a layout…'));
    for (const name of presets.keys()) preset.append(element('option', { value: name }, name));
    const details = element('div', { id: 'cyphra-preset-details', role: 'status' });
    const changesFor = state => Object.entries(presets.get(preset.value) || {})
      .filter(([key, value]) => state[key] !== value);
    const managed = changes => changes.some(([key]) =>
      Services.prefs.prefIsLocked(APPEARANCE_PREFERENCES[key].pref));
    const applyLayout = button(strip, 'Apply', () => {
      const changes = changesFor(appearanceState());
      if (busy || isPrivate() || !changes.length || managed(changes)) return;
      try {
        for (const [key, value] of changes) Appearance.set(key, value);
        Services.prefs.savePrefFile(null);
        status.textContent = preset.value + ' layout saved for this profile.';
        preset.focus();
      } finally {
        refreshAppearance();
      }
    });
    applyLayout.id = 'cyphra-apply-layout';
    strip.append(details);
    appearanceControls.push(state => {
      strip.hidden = isPrivate();
      const choice = presets.get(preset.value);
      const changes = changesFor(state);
      const locked = managed(changes);
      applyLayout.disabled = busy || strip.hidden || locked || !changes.length;
      const style = { cards: 'cards', tiles: 'tiles', list: 'a compact list' };
      details.textContent = choice
        ? `${choice.homeLayout} layout · ${choice.spacing} spacing · pins as ${style[choice.pinStyle]}.` +
          (locked ? ' A required setting is managed.' : changes.length ? ' Applies to this profile only.' : ' Already in use.')
        : 'Change page layout, spacing and pin style together. Bookmarks and widgets stay as they are.';
    });
    preset.addEventListener('change', refreshAppearance);
    home.append(element('h3', {}, 'Pinned sites'));
    home.append(element('p', { class: 'cyphra-setting-hint' },
      'Save a page with Ctrl+D to the Bookmarks Toolbar. Drag bookmarks in the Library to reorder pins. Move one into a folder to unpin it. Choose Reload pins on Home to see changes.'));
    if (win.PlacesCommandHook?.showPlacesOrganizer) {
      const manage = button(home, 'Arrange toolbar bookmarks…', () => {
        if (isPrivate()) return;
        panel.hidePopup();
        win.PlacesCommandHook.showPlacesOrganizer('BookmarksToolbar');
      });
      manage.id = 'cyphra-manage-pins';
      preferenceControls.push(() => { manage.disabled = busy || isPrivate(); });
    }
    const pinControls = element('div', { class: 'cyphra-pin-controls' });
    home.append(pinControls);
    const layoutSlot = element('div');
    home.append(element('h3', {}, 'Layout and shortcuts'), layoutSlot);
    home.append(element('h3', {}, 'Widgets'));
    const widget = (label, key, options) => {
      const pref = 'cyphra.home.widget.' + key;
      const input = field(home, label, { id: 'cyphra-widget-' + key }, 'select');
      for (const [value, title] of options) input.append(element('option', { value }, title));
      preferenceControls.push(() => {
        const saved = Services.prefs.getStringPref(pref, options[0][0]);
        input.value = !isPrivate() && options.some(([id]) => saved === id) ? saved : options[0][0];
        input.disabled = isPrivate() || Services.prefs.prefIsLocked(pref);
      });
      input.addEventListener('change', () => {
        if (!input.disabled && !isPrivate() && options.some(([id]) => id === input.value)) Services.prefs.setStringPref(pref, input.value);
      });
    };
    const off = ['off', 'Off'];
    widget('Blocked requests', 'ads', [['on', 'Show local count'], off]);
    widget('Mail shortcut', 'mail', [off, ['gmail','Gmail'], ['outlook','Outlook'], ['proton','Proton Mail']]);
    if (!everyday) {
      widget('News provider', 'news', [off, ['cisa','CISA'], ['ncsc','NCSC'], ['portswigger','PortSwigger']]);
      appearanceSelect(home, 'Maximum headlines', 'maxHeadlines', [['4','4 headlines'], ['6','6 headlines'], ['8','8 headlines']]);
    }
    widget('Weather provider', 'weather', [off, ['wttr','wttr.in · °C']]);
    const cityPref = 'cyphra.home.widget.city';
    const city = field(home, 'City or region only', { id: 'cyphra-widget-city', type: 'text', maxlength: 60, autocomplete: 'off' });
    preferenceControls.push(() => {
      city.value = isPrivate() ? '' : Services.prefs.getStringPref(cityPref, '');
      city.disabled = isPrivate() || Services.prefs.prefIsLocked(cityPref);
    });
    city.addEventListener('change', () => {
      if (isPrivate() || city.disabled) return;
      const { broadCity } = ChromeUtils.importESModule('resource://cyphra/modules/news-policy.sys.mjs');
      const value = broadCity(city.value);
      status.textContent = city.value.trim() && !value ? 'Enter a city name without numbers or special symbols.' : '';
      if (city.value.trim() && !value) {
        city.value = Services.prefs.getStringPref(cityPref, '');
        return;
      }
      city.value = value;
      Services.prefs.setStringPref(cityPref, value);
    });
    home.append(element('p', { class: 'cyphra-setting-hint' }, 'Use Load on Home to contact the chosen news or weather provider. Weather sends your city to wttr.in. Mail opens the selected website when clicked. Private windows hide online widgets.'));
    const pageLayout = element('div', { class: 'cyphra-page-layout' });
    layoutSlot.append(pageLayout);
    appearanceSelect(pageLayout, 'New tab spacing', 'spacing', [['compact','Compact'], ['standard','Standard'], ['airy','Airy']]);
    appearanceSelect(pageLayout, 'Ad count, weather and mail', 'widgets', [['auto','Side by side when possible'], ['stack','Stack vertically'], ['hide','Hide cards and keep choices']]);
    appearanceSelect(pageLayout, 'Page layout', 'homeLayout', everyday ? [['balanced','Balanced'], ['wide','Wide · more favorites'], ['focused','Focused · less clutter']] : [['balanced','Balanced · two columns'], ['wide','Wide · more room'], ['focused','Focused · one column']]);
    appearanceSelect(pageLayout, 'New tab background', 'backdrop', [['plain','Solid'], ['aurora','Aurora'], ['dots','Dot grid']]);
    const studio = element('fieldset', { class: 'cyphra-home-studio' });
    studio.append(element('legend', {}, 'Home Studio'));
    studioSlot.append(studio);
    const { homeGradient } = ChromeUtils.importESModule('resource://cyphra/modules/appearance.sys.mjs');
    const preview = element('div', { class: 'cyphra-studio-preview', role: 'img', 'aria-label': 'Homepage background preview' });
    preview.append(element('span', {}, edition.displayName), element('span', {}, 'Search or enter an address'));
    studio.append(preview);
    const selectStudio = (key, label, options) => {
      const fieldNode = field(studio, label, { id: 'cyphra-studio-' + key }, 'select');
      for (const [value, name] of options) fieldNode.append(element('option', { value }, name));
      return fieldNode;
    };
    const mode = selectStudio('mode', 'Background style', [['theme','Theme default'],['solid','Solid'],['gradient','Gradient']]);
    const start = field(studio, 'First colour', { id: 'cyphra-appearance-backgroundColor', type: 'color' });
    const end = field(studio, 'Second colour', { id: 'cyphra-studio-end', type: 'color' });
    const direction = selectStudio('direction', 'Fade direction', [['90','Right'],['180','Down'],['135','Down and right'],['225','Down and left'],['0','Up'],['270','Left'],['45','Up and right'],['315','Up and left']]);
    const blend = field(studio, 'Blend softness', { id: 'cyphra-studio-blend', type: 'range', min: 0, max: 100, step: 1 });
    const studioPresets = element('div', { class: 'cyphra-studio-actions', 'aria-label': 'Gradient presets' });
    studio.append(studioPresets);
    let savedTheme, savedColor, savedGradient, locked = false;
    const gradientValue = () => [start.value, end.value, direction.value, blend.value].join(',');
    const paint = () => {
      const grad = mode.value === 'gradient';
      start.disabled = locked || mode.value === 'theme';
      end.disabled = direction.disabled = blend.disabled = locked || !grad;
      if (preview.style) preview.style.background = grad ? homeGradient(gradientValue())?.css || savedTheme
        : mode.value === 'solid' ? start.value : savedTheme;
    };
    const restore = () => {
      const g = homeGradient(savedGradient);
      mode.value = g ? 'gradient' : savedColor ? 'solid' : 'theme';
      start.value = g?.start || savedColor || savedTheme;
      end.value = g?.end || '#425a90';
      direction.value = g?.angle || '135';
      blend.value = g?.blend || '100';
      paint();
    };
    for (const [label, first, second] of [['Midnight','#15142d','#5650a0'],['Sunset','#813d76','#ffab65'],['Coast','#087c83','#98dddf']]) {
      const preset = button(studioPresets, label, () => {
        if (locked) return;
        mode.value = 'gradient'; start.value = first; end.value = second;
        direction.value = '135'; blend.value = '100'; paint();
      });
      preset.style?.setProperty('--swatch', homeGradient([first,second,135,100].join(',')).css);
    }
    const studioActionRow = element('div', { class: 'cyphra-studio-actions' });
    studio.append(studioActionRow);
    const apply = button(studioActionRow, 'Apply', () => {
      if (locked) return;
      const isGradient = mode.value === 'gradient';
      const next = isGradient ? gradientValue() : '';
      const color = mode.value === 'theme' ? '' : start.value;
      saveAppearance('backgroundColor', color);
      saveAppearance('homeGradient', next);
    });
    button(studioActionRow, 'Cancel', restore);
    const reset = button(studioActionRow, 'Reset background', () => { mode.value = 'theme'; paint(); });
    for (const control of [mode,start,end,direction,blend]) {
      control.addEventListener('input', paint);
      control.addEventListener('change', paint);
    }
    panel.addEventListener('popuphidden', event => { if (event.target === panel) restore(); });
    appearanceControls.push(state => {
      const previous = [savedTheme, savedColor, savedGradient].join('|');
      savedTheme = state.resolvedTheme === 'light' ? '#f6f7f9' : '#101115';
      savedColor = state.backgroundColor;
      savedGradient = state.homeGradient;
      locked = ['backgroundColor','homeGradient'].some(key => Services.prefs.prefIsLocked(APPEARANCE_PREFERENCES[key].pref));
      for (const child of studioPresets.children) child.disabled = locked;
      mode.disabled = apply.disabled = reset.disabled = locked;
      if (previous !== [savedTheme, savedColor, savedGradient].join('|')) restore();
      else paint();
    });
    appearanceSelect(pageLayout, 'Header and search alignment', 'homeAlignment', [['center','Centered'], ['start','Leading edge']]);
    appearanceSelect(pageLayout, 'Homepage text size', 'homeTextSize', [['standard','Standard'], ['large','Large']]);
    appearanceCheck(home, 'Show the Cyphra logo and title', 'showBrand');
    appearanceSelect(pageLayout, 'Pinned sites', 'pinStyle', [['cards','Cards'], ['tiles','Tiles'], ['list','Compact list']]);
    appearanceCheck(home, 'Show the search field', 'showSearch');
    appearanceCheck(home, 'Bookmarks, history and download shortcuts', 'showLibrary');
    appearanceCheck(pinControls, 'Show pinned bookmarks', 'showPinned');
    appearanceSelect(pinControls, 'Maximum pinned bookmarks', 'maxPins', [['4','4 bookmarks'], ['8','8 bookmarks'], ['12','12 bookmarks']]);
    appearanceCheck(pinControls, 'Open pinned sites and articles in new tabs', 'openLinksInNewTabs');
    const copy = {
      import: 'Import browser data…',
      hint: 'Choose what to bring over from another browser in the import wizard.',
      failed: 'The browser import wizard could not open.',
    };
    let migration;
    try {
      migration = ChromeUtils.importESModule('resource:///modules/MigrationUtils.sys.mjs').MigrationUtils;
    } catch { /* Some distributions omit migration. */ }
    if (typeof migration?.showMigrationWizard === 'function') {
      const data = group('Data');
      for (const page of [transfer, data]) {
        page.append(element('p', { class: 'cyphra-setting-hint' }, copy.hint));
        const launch = button(page, copy.import, async () => {
          if (isPrivate()) return;
          panel.hidePopup();
          try { await migration.showMigrationWizard(win); }
          catch {
            if (!win.closed) Services.prompt.alert(win, edition.displayName, copy.failed);
          }
        });
        launch.id = page === data ? 'cyphra-import-data' : 'cyphra-import-appearance';
        preferenceControls.push(() => { launch.disabled = busy || isPrivate(); });
      }
    }
    const privacy = group('Privacy');
    privacy.append(element('h3', { id: 'cyphra-built-in-ad-blocker' }, 'Built-in ad blocker'));
    privacy.append(element('p', {}, everyday
      ? 'Cyphra blocks ads and trackers on this device by default. Use the shield beside the address bar to change blocking for one site.'
      : 'Ad and tracker blocking runs on this device and is on by default. To change protection for a particular site, open the shield next to the address bar. DNS provider settings are separate.'));
    const filterDate = element('p', { id: 'cyphra-filter-status', role: 'status' });
    const showFilterDate = (prefix = '') => {
      const value = CyphraPrivacy.info.updatedAt;
      filterDate.textContent = prefix + (value ? 'Filter lists last updated: ' + value.slice(0, 10) : 'Bundled filter lists.');
    };
    showFilterDate();
    privacy.append(filterDate);
    const refreshFilters = button(privacy, 'Update filter lists', async () => {
      if (isPrivate()) { filterDate.textContent = 'Update filter lists from a normal window.'; return; }
      refreshFilters.disabled = true;
      filterDate.textContent = 'Checking EasyList and EasyPrivacy…';
      try { await CyphraPrivacy.updateFilterLists({ isPrivate: isPrivate() }); showFilterDate('Filter lists updated. '); }
      catch (error) { filterDate.textContent = error.message; }
      finally { refreshFilters.disabled = false; }
    });
    refreshFilters.id = 'cyphra-update-filters';
    privacy.append(element('h3', {}, 'Live web protection'));
    privacy.append(element('p', {}, 'On by default. Blocks known phishing domains and their subdomains before requests, independently of ad-block exceptions. Threat data stays on this device. Source: CERT Polska Warning List (independent, not affiliated).'));
    const threatStatus = element('p', {role:'status'});
    const showThreatStatus = () => { const i = win.CyphraWebProtection.info; threatStatus.textContent = i.count.toLocaleString() + ' known threat domains · ' + i.updatedAt.slice(0,10) + (Date.now()-Date.parse(i.updatedAt)>7*86400000?' · List over 7 days old; update recommended':' · List current (within 7 days)'); };
    showThreatStatus(); privacy.append(threatStatus);
    const threatUpdate = button(privacy, 'Update threat list', async () => {
      if (isPrivate()) { threatStatus.textContent = 'Update from a normal window.'; return; }
      threatUpdate.disabled = true; threatStatus.textContent = 'Checking the threat list…';
      try { await win.CyphraWebProtection.update({isPrivate:isPrivate()}); showThreatStatus(); }
      catch (error) { threatStatus.textContent = error.message; }
      finally { threatUpdate.disabled = false; }
    });
    const inspectInput = field(privacy, 'Check a website locally', {type:'text', autocomplete:'off', placeholder:'example.org',maxlength:'2048'});
    const inspectStatus=element('p',{role:'status'}); privacy.append(inspectStatus);
    const messages={listed:'Listed threat: this destination is blocked.', 'not-listed':'Not listed. This is not a guarantee of safety.', invalid:'Enter a valid website address without credentials.',unavailable:'Protection is still starting.'};
    button(privacy,'Check website',()=>{inspectStatus.textContent=messages[win.CyphraWebProtection.inspect(inspectInput.value)];});
    privacy.append(element('p', {}, 'The check runs only on this device. Nothing is visited or sent to the list provider.'));
    privacy.append(element('p', {}, everyday ? 'Ad and tracker blocking, Global Privacy Control and HTTPS upgrades are already on. Manage your history and site permissions here.' : 'Telemetry deny rules remain active in both profiles. Cyphra Shields and native tracking protection work alongside Global Privacy Control and HTTPS upgrades.'));
    checkbox(privacy, 'Keep browsing history', 'places.history.enabled');
    if (!everyday) {
      checkbox(privacy, 'Enable WebGL for compatible websites', 'webgl.disabled', true);
      checkbox(privacy, 'Stronger fingerprint resistance (may change website behavior)', 'privacy.resistFingerprinting');
    }
    checkbox(privacy, 'Clear selected browsing data when Cyphra closes', 'privacy.sanitize.sanitizeOnShutdown');
    button(privacy, 'Site permissions and data controls', () => { panel.hidePopup(); win.openPreferences('privacy'); });
    const dns = group('DNS');
    dns.append(element('p', {}, 'Choose the resolver for this profile. Encrypted choices require HTTPS DNS and fail visibly if unavailable; they never silently use system DNS.'));
    const dnsAPI = () => ChromeUtils.importESModule('resource://cyphra/modules/dns.sys.mjs').DNS;
    const resolver = field(dns, 'DNS resolver', { id: 'cyphra-dns-resolver' }, 'select');
    for (const [value, label] of [['system','System settings'], ['toxitech','ToxiTech — dns.toxitechnetwork.org'], ['quad9','Quad9'], ['cloudflare','Cloudflare'], ['custom','Custom encrypted DNS']]) {
      resolver.append(element('option', { value }, label));
    }
    const customURI = field(dns, 'Custom HTTPS DNS endpoint', { type: 'url', autocomplete: 'off', placeholder: 'https://resolver.example/dns-query', id: 'cyphra-dns-custom' });
    const customRow = customURI.parentElement;
    const dnsInfo = element('p', { id: 'cyphra-dns-info', class: 'cyphra-setting-summary' }); dns.append(dnsInfo);
    const showCustom = () => { customRow.hidden = resolver.value !== 'custom'; };
    resolver.addEventListener('change', showCustom);
    button(dns, 'Save DNS choice', async () => {
      await dnsAPI().configure({ selection: resolver.value, uri: customURI.value });
      refreshDNS(); status.textContent = 'DNS choice saved for this profile.';
    }).id = 'cyphra-dns-save';
    if (!everyday) {
      dns.append(element('h3', {}, 'Check resolution'));
      const hostname = field(dns, 'Test a hostname', { type: 'text', value: 'example.com', autocomplete: 'off', id: 'cyphra-dns-host' });
      button(dns, 'Test DNS', async () => {
        status.textContent = 'Testing the saved DNS configuration…';
        const { testDNS } = ChromeUtils.importESModule('resource://cyphra/modules/dns.sys.mjs');
        const result = await testDNS(win, hostname.value);
        status.textContent = `${result.hostname}: ${result.addresses.join(', ')} · ${result.milliseconds} ms`;
      }).id = 'cyphra-test-dns';
    }
    function refreshDNS() {
      const info = dnsAPI().info(); resolver.value = info.selection; customURI.value = info.selection === 'custom' ? info.uri : '';
      showCustom();
      dnsInfo.textContent = info.mode === 5 ? 'Using this device’s system DNS settings. DNS transport is controlled by the operating system.' : info.encryptedOnly ? 'Encrypted DNS: ' + info.uri : 'Native DNS settings allow system fallback. Select and save an explicit DNS choice above.';
    }
    const sync = group('Device sync');
    sync.append(element('p', {}, 'Link your own devices with end-to-end encryption. Sync merges HTTP(S) bookmarks and supported settings; passwords, history, open tabs and cookies stay local.'));
    const syncInfo = element('p', { id: 'cyphra-sync-info', class: 'cyphra-setting-summary', role: 'status' }); sync.append(syncInfo);
    const setup = element('div', { id: 'cyphra-sync-setup' }); sync.append(setup);
    const setupActions = actionRow(setup);
    let syncSetupChoice = 'pair';
    const choosePair = button(setupActions, 'Link this device', () => { syncSetupChoice = 'pair'; invitation.value = ''; refreshSyncSetup(); pairing.focus(); });
    const chooseCreate = button(setupActions, 'Set up first device', () => { syncSetupChoice = 'create'; pairing.value = ''; refreshSyncSetup(); server.focus(); });
    choosePair.id = 'cyphra-sync-choose-pair'; chooseCreate.id = 'cyphra-sync-choose-create';
    const pairForm = element('div', { id: 'cyphra-sync-link-form' }); setup.append(pairForm);
    pairForm.append(element('p', {}, 'On your already-linked Cyphra device, open Settings → Device sync → Copy linking code. Paste that complete code below.'));
    const pairing = field(pairForm, 'Linking code', { type: 'password', autocomplete: 'off', id: 'cyphra-sync-pair', maxlength: '4096', spellcheck: 'false' });
    const pairPreview = element('p', { id: 'cyphra-sync-pair-preview', class: 'cyphra-setting-summary', role: 'status' }); pairForm.append(pairPreview);
    const createForm = element('div', { id: 'cyphra-sync-create-form', hidden: 'hidden' }); setup.append(createForm);
    createForm.append(element('p', {}, 'First device? Enter the HTTPS sync server and its private invitation. Creating a vault uploads an encrypted copy of supported local data.'));
    const server = field(createForm, 'HTTPS sync server', { type: 'url', value: edition.defaultSyncEndpoint || '', autocomplete: 'off', placeholder: 'https://your-server.example/cyphra-sync', id: 'cyphra-sync-server' });
    const invitation = field(createForm, 'Vault creation invitation', { type: 'password', autocomplete: 'off', id: 'cyphra-sync-invite', maxlength: '128', spellcheck: 'false' });
    const syncMod = () => ChromeUtils.importESModule('resource://cyphra/modules/sync.sys.mjs');
    const syncAPI = () => syncMod().Sync;
    const guarded = async task => {
      if (isPrivate()) throw new Error('Manage sync and updates from a normal window.');
      if (busy) return;
      busy = true; for (const node of actions) node.disabled = true;
      try { await task(); } finally { busy = false; refresh(); }
    };
    const create = button(actionRow(createForm), 'Create encrypted vault', () => guarded(async () => {
      status.textContent = 'Creating an encrypted vault…';
      await syncAPI().newPair(server.value, invitation.value);
      invitation.value = '';
      status.textContent = 'Vault created and uploaded. Choose Copy linking code to add your other device.';
    })); create.id = 'cyphra-sync-create';
    const pair = button(actionRow(pairForm), 'Link & sync', () => guarded(async () => {
      status.textContent = 'Verifying code and merging your data…';
      const result = await syncAPI().linkAndSync(pairing.value);
      pairing.value = '';
      status.textContent = 'Device linked and synced · ' + result.items + ' items';
    })); pair.id = 'cyphra-sync-pair-device';
    const connected = element('div', { id: 'cyphra-sync-connected', hidden: 'hidden' }); sync.append(connected);
    connected.append(element('h3', {}, 'Your devices'));
    connected.append(element('p', {}, 'Use Sync now to exchange changes. To link another device, copy its code and paste it into that device’s settings. The code grants full vault access; keep it private.'));
    const syncActions = actionRow(connected);
    const now = button(syncActions, 'Sync now', () => guarded(async () => {
      status.textContent = 'Synchronizing…'; const result = await syncAPI().sync();
      status.textContent = 'Sync completed · ' + result.items + ' items · revision ' + result.revision;
    })); now.id = 'cyphra-sync-now';
    const copyCode = button(syncActions, 'Copy linking code', () => guarded(async () => {
      const generation = panelGeneration;
      const value = await syncAPI().pairingCode();
      if (panel.state !== 'open' || generation !== panelGeneration || isPrivate()) return;
      Cc['@mozilla.org/widget/clipboardhelper;1'].getService(Ci.nsIClipboardHelper).copyString(value);
      status.textContent = 'Code copied privately. Paste on your other device; avoid public chats and shared clipboards.';
    })); copyCode.id = 'cyphra-sync-copy-code';
    const code = element('textarea', { readonly: 'readonly', hidden: 'hidden', id: 'cyphra-sync-code', 'aria-label': 'Private device linking code', spellcheck: 'false' });
    const reveal = button(syncActions, 'Show linking code', () => guarded(async () => {
      if (!code.hidden) { clearRevealedCode(); return; }
      const generation = panelGeneration;
      const value = await syncAPI().pairingCode();
      if (panel.state === 'open' && generation === panelGeneration && !isPrivate()) { code.value = value; code.hidden = false; reveal.textContent = 'Hide linking code'; }
      status.textContent = 'Anyone with this code can read or change the vault. Share it only with your own devices.';
    })); reveal.id = 'cyphra-sync-reveal-code';
    connected.append(code);
    function clearRevealedCode() { code.value = ''; code.hidden = true; reveal.textContent = 'Show linking code'; }
    const disconnect = button(connected, 'Disconnect this device', () => guarded(async () => {
      if (!Services.prompt.confirm(win, 'Disconnect this device?', 'Your local bookmarks and settings stay here. Any previously copied linking code remains valid.')) return;
      await syncAPI().disconnect(); clearRevealedCode();
      syncSetupChoice = 'pair'; server.value = edition.defaultSyncEndpoint || '';
      status.textContent = 'Device disconnected. Local bookmarks and settings are kept.';
    }));
    disconnect.id = 'cyphra-sync-disconnect';
    function refreshSyncSetup() {
      pairForm.hidden = syncSetupChoice !== 'pair';
      createForm.hidden = syncSetupChoice !== 'create';
      choosePair.setAttribute('aria-pressed', String(syncSetupChoice === 'pair'));
      chooseCreate.setAttribute('aria-pressed', String(syncSetupChoice === 'create'));
      refreshPairingPreview();
    }
    function refreshPairingPreview() {
      const info = syncAPI().info();
      pair.disabled = true;
      if (!pairing.value.trim()) { pairPreview.textContent = 'The code includes its server and profile. No separate server address is needed.'; return; }
      try {
        const parsed = syncMod().parsePairingCode(pairing.value);
        if (parsed.scope && (parsed.scope.edition !== info.scope.edition || parsed.scope.mode !== info.scope.mode)) {
          pairPreview.textContent = 'This code is for ' + parsed.scope.edition + ' · ' + parsed.scope.mode + '. Open the matching Cyphra edition and profile.'; return;
        }
        if (!parsed.scope && (info.scope.edition !== 'team' || info.scope.mode !== 'work')) {
          pairPreview.textContent = 'This older code is only compatible with the Team Work profile.'; return;
        }
        pairPreview.textContent = 'Connect to ' + parsed.endpoint + ' · Code format matches. The vault is verified when you link.';
        pair.disabled = info.configured || isPrivate() || busy;
      } catch { pairPreview.textContent = 'Paste the complete linking code from your other device.'; }
    }
    pairing.addEventListener('input', refreshPairingPreview);
    const updates = group('Updates');
    updates.append(element('p', { class: 'cyphra-installed-version' }, 'Cyphra ' + doc.documentElement.getAttribute('cyphra-version')));
    updates.append(element('p', {}, 'Signed GitHub updates preserve this profile. For offline verification, keep cyphra-update.json beside the installer.'));
    if (Services.appinfo?.OS === 'WINNT') {
      updates.append(element('p', {}, 'Cyphra starts the Windows installer and then asks the browser to close. Follow the installer prompts to finish the update.'));
    }
    const launchUpdate = file => {
      if (Services.appinfo.OS === 'WINNT') {
        const log = message => {
          // Native exceptions can include the full profile or download path.
          try { Services.console.logStringMessage('[Cyphra Windows update] ' + message); } catch {}
        };
        let stage = 'init';
        log('Preparing installer process');
        try {
          const process = Cc['@mozilla.org/process/util;1'].createInstance(Ci.nsIProcess);
          process.init(file);
          // Keep the normal Windows shell security and reputation checks.
          process.noShell = false;
          process.startHidden = false;
          stage = 'runwAsync';
          process.runwAsync([], 0, null, false);
          stage = 'process confirmation';
          if (!Number.isInteger(process.pid) || process.pid <= 0) {
            throw new Error('Windows did not report an installer process.');
          }
        } catch (error) {
          const code = Number.isInteger(error?.result) ? ' nsresult=' + (error.result >>> 0) : '';
          log(stage + ' failed' + code);
          throw new Error('Could not start the Windows installer. Cyphra will stay open. Try again from Settings → Updates.');
        }
        log('Launch request accepted. Requesting browser shutdown.');
      } else {
        const app = Services.dirsvc.get('GreD', Ci.nsIFile).parent;
        const helper = app.clone(); helper.append('cyphra-update');
        if (!helper.isExecutable()) throw new Error('This installation is missing the Cyphra update helper.');
        const process = Cc['@mozilla.org/process/util;1'].createInstance(Ci.nsIProcess);
        process.init(helper);
        const args = ['--archive', file.path, '--install', app.path, '--wait-for-close'];
        process.runwAsync(args, args.length, null, false);
      }
      Services.startup.quit(Ci.nsIAppStartup.eAttemptQuit);
    };
    const updateAPI = () => ChromeUtils.importESModule('resource://cyphra/modules/github-updates.sys.mjs').GitHubUpdates;
    let token, saveToken, forgetToken;
    if (!edition.public) {
      updates.append(element('h3', {}, 'Private repository access'));
      updates.append(element('p', {}, `${edition.repository || 'The configured repository'} requires a device token with Contents read access. It stays in the browser credential vault.`));
      token = field(updates, 'GitHub read token', { type: 'password', autocomplete: 'off', id: 'cyphra-github-token' });
      const credentials = actionRow(updates);
      saveToken = button(credentials, 'Save token', () => guarded(async () => { await updateAPI().configureToken(token.value); token.value = ''; status.textContent = 'GitHub update access configured.'; }));
      forgetToken = button(credentials, 'Forget token', () => guarded(async () => { await updateAPI().forgetToken(); token.value = ''; status.textContent = 'Update credential removed.'; }));
    }
    const automaticLabel = element('label', { class: 'cyphra-setting-check' });
    const automatic = element('input', { type: 'checkbox', id: 'cyphra-update-automatic' });
    automaticLabel.append(automatic, element('span', {}, 'Check for releases automatically')); updates.append(automaticLabel);
    automatic.addEventListener('change', () => {
      if (isPrivate()) { automatic.checked = updateAPI().info().automatic; return; }
      try { updateAPI().setAutomatic(automatic.checked); refresh(); } catch (error) { status.textContent = error.message || String(error); }
    });
    const updateInfo = element('p', { id: 'cyphra-update-info', class: 'cyphra-setting-summary' }); updates.append(updateInfo);
    const updateActions = actionRow(updates);
    const check = button(updateActions, 'Check GitHub', () => guarded(async () => {
      status.textContent = 'Checking releases…'; await updateAPI().check();
      status.textContent = updateAPI().info().available ? 'A signed release is available.' : 'GitHub has no newer stable release for this installation.';
    })); check.id = 'cyphra-check-updates';
    const download = button(updateActions, 'Download update', () => guarded(async () => {
      status.textContent = 'Downloading and verifying the release…'; await updateAPI().download();
      status.textContent = 'Signed release downloaded and verified.';
    })); download.id = 'cyphra-download-update';
    const install = button(updateActions, 'Install and close Cyphra…', () => guarded(async () => {
      const path = await updateAPI().prepareInstall();
      if (Services.appinfo.OS === 'WINNT' && (win.closed || isPrivate())) return;
      const file = Cc['@mozilla.org/file/local;1'].createInstance(Ci.nsIFile); file.initWithPath(path); launchUpdate(file);
    })); install.id = 'cyphra-github-install';
    const update = button(updates, 'Choose an offline update…', () => guarded(async () => {
      const picker = Cc['@mozilla.org/filepicker;1'].createInstance(Ci.nsIFilePicker);
      picker.init(win.browsingContext, 'Choose a Cyphra release', Ci.nsIFilePicker.modeOpen);
      picker.appendFilter('Cyphra release', Services.appinfo.OS === 'WINNT' ? '*.exe' : '*.tar.gz');
      const result = await new Promise(resolve => picker.open(resolve));
      if (result !== Ci.nsIFilePicker.returnOK || !picker.file) return;
      const file = picker.file;
      const { inspectOfflineUpdate, recheckOfflineUpdate } = ChromeUtils.importESModule('resource://cyphra/modules/offline-update.sys.mjs');
      status.textContent = 'Checking the offline package…';
      const checked = await inspectOfflineUpdate(file, Services.appinfo.OS, updateAPI().info().currentVersion);
      if (win.closed || isPrivate()) return;
      const action = checked.reinstall ? 'Reinstall' : 'Install';
      const trust = checked.signed ? 'Cyphra verified the signed release and package hash.'
        : (checked.checksum ? 'The SHA-256 checksum matches. ' : '') +
          'Cyphra could not verify the publisher. Continue only if you trust the source and have checked this hash independently.';
      const prompt = Services.prompt;
      const flags = prompt.BUTTON_TITLE_IS_STRING * prompt.BUTTON_POS_0 |
        prompt.BUTTON_TITLE_CANCEL * prompt.BUTTON_POS_1 | prompt.BUTTON_POS_1_DEFAULT;
      const answer = prompt.confirmEx(win, `${action} ${edition.displayName} ${checked.version}?`,
        `${checked.name}\n\n${trust}\n\nSHA-256\n${checked.sha256}\n\nCyphra will close to run the installer.`,
        flags, action + ' and close Cyphra', null, null, null, {});
      if (answer !== 0) { status.textContent = 'Installation canceled.'; return; }
      status.textContent = 'Rechecking the selected file…';
      await recheckOfflineUpdate(file, checked);
      if (win.closed || isPrivate()) return;
      launchUpdate(file);
    })); update.id = 'cyphra-install-update';
    function refresh() {
      const mode = win.CyphraModes?.info().mode;
      context.textContent = [everyday ? '' : mode === 'work' ? 'Work profile' : mode === 'personal' ? 'Personal profile' : '', everyday ? 'Cyphra Home' : edition.public ? 'Public edition' : edition.organization || ''].filter(Boolean).join(' · ');
      for (const node of actions) node.disabled = busy;
      for (const apply of preferenceControls) apply();
      refreshAppearance();
      refreshDNS();
      const info = syncAPI().info(); const privateWindow = isPrivate();
      const scopeLabel = info.scope.edition + ' · ' + info.scope.mode;
      syncInfo.textContent = privateWindow ? 'Device sync is managed from normal windows.' :
        info.configured ? 'Linked · ' + scopeLabel + ' · ' + info.endpoint +
          (info.lastSync ? ' · Last successful sync: ' + new Date(info.lastSync).toLocaleString() : ' · First sync not completed.') :
          'Not linked · ' + scopeLabel + '. Choose link or first-device setup.';
      setup.hidden = info.configured || privateWindow;
      connected.hidden = !info.configured || privateWindow;
      if (info.configured || privateWindow) { pairing.value = ''; invitation.value = ''; }
      if (!info.configured || privateWindow) clearRevealedCode();
      server.disabled = invitation.disabled = pairing.disabled = privateWindow || busy || info.configured;
      create.disabled = choosePair.disabled = chooseCreate.disabled = info.configured || privateWindow || busy;
      now.disabled = reveal.disabled = copyCode.disabled = disconnect.disabled = !info.configured || privateWindow || busy;
      refreshSyncSetup();
      const release = updateAPI().info();
      const updateDisabled = privateWindow || release.busy || busy;
      if (token) token.disabled = saveToken.disabled = forgetToken.disabled = updateDisabled;
      automatic.disabled = update.disabled = updateDisabled;
      automatic.checked = release.automatic;
      const configured = release.requiresToken === false || release.configured;
      check.disabled = updateDisabled || !configured;
      download.disabled = updateDisabled || !release.available;
      install.disabled = updateDisabled || !release.downloaded;
      updateInfo.textContent = privateWindow ? 'Updates are managed from normal windows.' : release.lastError || (release.downloaded ? `Verified ${release.downloaded.version} is ready to install.` : release.available ? `Release ${release.available.version} is available.` : configured ? `${edition.public ? 'Public releases are available without a token.' : 'GitHub access configured.'}${release.lastCheck ? ' Last check: ' + new Date(release.lastCheck).toLocaleString() : ' No check has run yet.'}` : 'GitHub access is not configured. Offline updates remain available.');
    }
    const { dismissSetup } = ChromeUtils.importESModule('resource://cyphra/modules/setup.sys.mjs');
    let previousControl = null, setupMode = false, setupShown = false, restoreAnchor = false;
    const finish = element('button', { type: 'button', id: 'cyphra-setup-finish' }, 'Finish setup');
    const skip = element('button', { type: 'button', id: 'cyphra-setup-skip' }, 'Skip');
    const back = element('button', { type: 'button', id: 'cyphra-setup-back' }, 'Back');
    const next = element('button', { type: 'button', id: 'cyphra-setup-next' }, 'Next');
    footer.append(skip, back, next, finish);
    let step = 0;
    let focusTimer = null, disposed = false;
    function cancelFocus() {
      if (focusTimer !== null) win.clearTimeout(focusTimer);
      focusTimer = null;
      win.removeEventListener('focusin', checkFocus, { capture: true });
      win.removeEventListener('pointerdown', cancelFocus, { capture: true });
    }
    function checkFocus() {
      if (!browserFocused() && doc.activeElement !== title) cancelFocus();
    }
    function activeWindow() {
      return !disposed && !win.closed && Services.focus.activeWindow === win &&
        doc.hasFocus() && !doc.querySelector('dialog[open], :modal');
    }
    function setupAvailable() {
      return setupMode && setupShown && !disposed && !win.closed && !isPrivate() &&
        ['showing', 'open'].includes(panel.state) && !doc.querySelector('dialog[open], :modal') &&
        !win.gURLBar?.view?.isOpen &&
        !Array.from(doc.querySelectorAll('panel, menupopup')).some(other =>
          other !== panel && ['showing', 'open'].includes(other.state));
    }
    function setupActive() {
      return setupAvailable() && panel.state === 'open' &&
        Services.focus.activeWindow === win && doc.hasFocus();
    }
    function focusChrome(node) {
      if (!node || node.isConnected === false) return false;
      try {
        Services.focus.setFocus(node, Ci.nsIFocusManager.FLAG_NOSCROLL);
      } catch {
        // Some chrome targets only support DOM focus.
      }
      if (doc.activeElement !== node) node.focus({ preventScroll: true });
      return doc.activeElement === node;
    }
    function browserFocused() {
      const active = doc.activeElement;
      // GTK reports the chrome body as its transient focus owner while opening
      // this no-autohide panel. Unlike a real toolbar control, the body isn't
      // a user-selected target that should cancel welcome focus recovery.
      return !active || active === win.gBrowser.selectedBrowser ||
        active === doc.documentElement || (active.localName === 'body' && !panel.contains(active));
    }
    function focusStep(initial) {
      cancelFocus();
      if (!setupMode || !setupShown) return;
      const browser = win.gBrowser.selectedBrowser;
      const fromStep = initial && panel.contains(initial);
      let remaining = 16, activated = false;
      // GTK activation and browser refocus can both arrive after popupshown.
      function attempt() {
        focusTimer = null;
        const foreground = Services.focus.activeWindow;
        if (!setupAvailable() || win.gBrowser.selectedBrowser !== browser ||
            (foreground && foreground !== win) ||
            (!browserFocused() && doc.activeElement !== title &&
              !(fromStep && doc.activeElement === initial))) return cancelFocus();
        const ready = panel.state === 'open' && foreground === win && doc.hasFocus();
        if (activated && !ready) return cancelFocus();
        const last = remaining-- === 0;
        if (last) cancelFocus();
        else focusTimer = win.setTimeout(attempt, 50);
        if (!ready) return;
        activated = true;
        if (doc.activeElement === title || focusChrome(title) || !last) return;
        if (setupActive() && win.gBrowser.selectedBrowser === browser &&
            (browserFocused() || (fromStep && doc.activeElement === initial))) focusChrome(close);
      }
      win.addEventListener('focusin', checkFocus, true);
      win.addEventListener('pointerdown', cancelFocus, true);
      attempt();
    }
    function setupKey(event) {
      cancelFocus();
      if (!setupMode || !setupShown || event.defaultPrevented ||
          event.altKey || event.ctrlKey || event.metaKey ||
          !['Tab', 'Escape'].includes(event.key) || !setupActive()) return;
      const outside = browserFocused();
      if (!outside && !panel.contains(doc.activeElement)) return;
      if (event.key === 'Escape') {
        event.preventDefault();
        event.stopPropagation();
        closeSettings();
        return;
      }
      const last = finish.hidden ? next : finish;
      const current = doc.activeElement;
      if (outside || (event.shiftKey ? current === close || current === title : current === last)) {
        if (focusChrome(event.shiftKey ? last : close)) event.preventDefault();
      }
    }
    function stopSetupFocus() {
      cancelFocus();
      win.removeEventListener('keydown', setupKey, { capture: true });
      win.removeEventListener('deactivate', cancelFocus);
    }
    panel.addEventListener('popuphiding', event => {
      if (event.target === panel) stopSetupFocus();
    });
    function showStep(index) {
      step = index;
      let current = -1;
      for (const child of appearance.children) {
        if (steps.includes(child)) current++;
        child.toggleAttribute('data-inactive', setupMode && current >= 0 && current !== step);
      }
      back.hidden = !setupMode || !step;
      skip.hidden = next.hidden = !setupMode || step === steps.length - 1;
      finish.hidden = !setupMode || !next.hidden;
      if (!setupMode) return;
      context.textContent = (step + 1) + ' of ' + steps.length + ' · Changes save as you go. Reopen in Settings → Appearance.';
      title.textContent = step ? steps[step].textContent : 'Welcome to ' + edition.displayName;
      panel.setAttribute('aria-label', title.textContent);
      pages.scrollTop = 0;
      status.textContent = '';
      focusStep(doc.activeElement);
    }
    skip.addEventListener('click', closeSettings);
    back.addEventListener('click', () => showStep(step - 1));
    next.addEventListener('click', () => showStep(step + 1));
    finish.addEventListener('click', closeSettings);
    function closeSettings() {
      restoreAnchor = true;
      panel.hidePopup();
    }
    function setMode(enabled) {
      stopSetupFocus();
      setupMode = enabled;
      if (enabled) panel.setAttribute('aria-modal', 'true');
      else panel.removeAttribute('aria-modal');
      if (enabled) panel.setAttribute('noautohide', 'true');
      else panel.removeAttribute('noautohide');
      content.toggleAttribute('data-setup', enabled);
      title.textContent = enabled ? 'Welcome to ' + edition.displayName : 'Settings';
      panel.setAttribute('aria-label', enabled ? title.textContent : 'Cyphra settings');
      tabs.hidden = layoutTitle.hidden = enabled;
      close.setAttribute('aria-label', enabled ? 'Close setup' : 'Close settings');
      close.setAttribute('title', enabled ? 'Close setup' : 'Close settings');
      reopen.hidden = enabled || isPrivate();
      if (win.matchMedia('(prefers-reduced-motion: reduce)').matches) panel.setAttribute('animate', 'false');
      else panel.removeAttribute('animate');
      showStep(0);
      if (enabled) {
        layoutControls.append(pageLayout);
      } else {
        layoutSlot.append(pageLayout);
      }
    }
    panel.addEventListener('popupshown', event => {
      if (event.target !== panel) return;
      if (setupMode) {
        setupShown = true;
        win.addEventListener('keydown', setupKey, true);
        win.addEventListener('deactivate', cancelFocus);
        focusStep(previousControl);
        previousControl = null;
        return;
      }
      groups.find(entry => !entry.item.hidden)?.tab.focus();
    });
    function persistSetup() {
      if (!setupShown) return;
      setupShown = false;
      try { dismissSetup(Services.prefs); }
      catch (error) { Cu.reportError(error); }
    }
    panel.addEventListener('popuphidden', event => {
      if (event.target !== panel) return;
      preset.value = '';
      persistSetup();
      if (setupMode) setMode(false);
      if (restoreAnchor && activeWindow()) {
        focusChrome(doc.getElementById('cyphra-settings-toolbar') || anchor);
      }
      restoreAnchor = false;
      panelGeneration++;
      if (token) token.value = '';
      invitation.value = ''; pairing.value = ''; clearRevealedCode(); syncSetupChoice = 'pair'; server.value = edition.defaultSyncEndpoint || '';
    });
    panel.addEventListener('keydown', event => {
      if (!event.defaultPrevented && event.key === 'Escape' && (!setupMode || setupActive())) {
        event.preventDefault();
        closeSettings();
      }
    });
    const appearanceObserver = { observe: refreshAppearance };
    for (const name of ['cyphra.ui.', 'cyphra.home.', 'browser.uidensity', 'browser.toolbars.bookmarks.visibility']) Services.prefs.addObserver(name, appearanceObserver);
    win.addEventListener('unload', () => {
      disposed = true;
      stopSetupFocus();
      persistSetup();
      for (const name of ['cyphra.ui.', 'cyphra.home.', 'browser.uidensity', 'browser.toolbars.bookmarks.visibility']) Services.prefs.removeObserver(name, appearanceObserver);
    }, { once: true });
    win.CyphraSettings = { open(target, category) {
      if (category === 'setup' && isPrivate()) return;
      if (panel.state === 'open' || panel.state === 'showing') {
        if (!setupMode) {
          const selected = groups.find(item => item.item.id === 'cyphra-settings-' + category);
          if (selected) choose(selected, true);
        }
        return;
      }
      anchor = target; status.textContent = ''; refresh();
      previousControl = panel.contains(doc.activeElement) ? doc.activeElement : null;
      setMode(category === 'setup');
      if (setupMode) category = 'appearance';
      const entry = groups.find(item => item.item.id === 'cyphra-settings-' + category);
      if (entry) choose(entry);
      if (setupMode) {
        const x = Math.max(16, Math.round((win.innerWidth - 820) / 2));
        const y = Math.max(24, Math.round((win.innerHeight - 660) / 2));
        panel.openPopup(null, '', x, y, false, false);
        return;
      }
      panel.openPopup(target, 'after_end', 0, 0, false, false);
    } };
  }
  return { install };
})();
