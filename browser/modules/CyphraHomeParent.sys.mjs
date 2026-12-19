/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. https://mozilla.org/MPL/2.0/ */
import { EDITION } from './edition.sys.mjs';
import { News } from './news.sys.mjs';
import { Privacy } from './privacy.sys.mjs';
import { NEWS_FEEDS, broadCity, headlineText, safeHomeURL } from './news-policy.sys.mjs';
import { PlacesUtils } from 'resource://gre/modules/PlacesUtils.sys.mjs';
import { PrivateBrowsingUtils } from 'resource://gre/modules/PrivateBrowsingUtils.sys.mjs';
import { dismissSetup } from './setup.sys.mjs';
import { Appearance } from './appearance.sys.mjs';

const HOME_URI = 'resource://cyphra-home/newtab.xhtml';

const mailSites = Object.freeze({
  gmail: 'https://mail.google.com/', outlook: 'https://outlook.live.com/', proton: 'https://mail.proton.me/',
});
function widgets(isPrivate) {
  const read = (key, fallback = 'off') => Services.prefs.getStringPref('cyphra.home.widget.' + key, fallback);
  if (isPrivate) return {};
  const provider = EDITION.id === 'home' ? undefined : NEWS_FEEDS.find(feed => feed.id === read('news'));
  const news = { provider: provider?.id, publisher: provider?.label };
  if (Services.prefs.getStringPref('cyphra.home.widgets', 'auto') === 'hide') return news;
  const ads = read('ads', 'on') === 'on';
  const count = ads && Privacy.ready ? Privacy.totals?.blocked : null;
  const local = { ads, count: Number.isSafeInteger(count) && count >= 0 ? count : null };
  const mail = read('mail');
  return { ...local, ...news,
    mail: Object.hasOwn(mailSites, mail) ? mail : null,
    weather: read('weather') === 'wttr', city: read('weather') === 'wttr' ? broadCity(read('city', '')) : '' };
}

function homeLayout(appearance, cards) {
  return {
    showSearch: appearance.showSearch, showLibrary: appearance.showLibrary, showPinned: appearance.showPinned,
    showBriefing: Boolean(cards.provider),
    maxPins: appearance.maxPins, maxHeadlines: appearance.maxHeadlines,
    openLinksInNewTabs: appearance.openLinksInNewTabs, layout: appearance.homeLayout,
  };
}
async function bookmarks(maxPins) {
  const pins = [];
  // Only direct toolbar entries, in their native order. No history, favicons,
  // remote lookup, executable bookmarklets or local filesystem links.
  await PlacesUtils.bookmarks.fetch({ parentGuid: PlacesUtils.bookmarks.toolbarGuid }, item => {
    if (pins.length >= maxPins || item.type !== PlacesUtils.bookmarks.TYPE_BOOKMARK) return;
    const url = safeHomeURL(item.url?.href);
    if (!url) return;
    const hostname = new URL(url).hostname;
    pins.push({ title: headlineText(item.title) || hostname, url, hostname });
  });
  return pins;
}

export class CyphraHomeParent extends JSWindowActorParent {
  actorCreated() {
    this._appearanceObserver = { observe: () => {
      if (this.manager.documentURI?.spec !== HOME_URI) return;
      try { this.sendAsyncMessage('Cyphra:HomeChanged'); } catch { /* Closing tab. */ }
    } };
    for (const name of ['cyphra.home.', 'cyphra.ui.', 'browser.uidensity']) Services.prefs.addObserver(name, this._appearanceObserver);
  }

  async receiveMessage(message) {
    // A resource page can only use this actor in its own top-level context.
    // The caller cannot supply a feed URL, bookmark query, navigation target,
    // private flag or arbitrary privileged operation.
    if (this.manager.documentURI?.spec !== HOME_URI || this.browsingContext !== this.browsingContext.top) return null;
    const browser = this.browsingContext.top.embedderElement;
    // ownerGlobal is a browser-window convenience getter and is not exposed
    // on the parent actor's XUL element in every Gecko configuration.
    const window = browser?.ownerDocument?.defaultView;
    if (!window || window.document.documentElement.getAttribute('windowtype') !== 'navigator:browser') return null;
    const isPrivate = PrivateBrowsingUtils.isWindowPrivate(window);
    const cards = widgets(isPrivate);
    if (message.name === 'Cyphra:Mail' && cards.mail) {
      window.openWebLinkIn(mailSites[cards.mail], 'tab');
      return { opened: true };
    }
    if (message.name === 'Cyphra:Weather' && cards.weather && cards.city && !this._loadingWeather) {
      this._loadingWeather = true;
      try { return { temperature: await News.weather(cards.city), city: cards.city }; }
      catch { return null; }
      finally { this._loadingWeather = false; }
    }
    const welcomePref = 'cyphra.home.welcomeDismissed';
    const welcome = !isPrivate && !Services.prefs.getBoolPref(welcomePref, false)
      && !Services.prefs.prefIsLocked(welcomePref);
    if (message.name === 'Cyphra:Welcome') {
      if (!welcome) return null;
      if (message.data?.action === 'start') {
        const anchor = window.document.getElementById('cyphra-settings-toolbar');
        if (!anchor || !window.CyphraSettings) return null;
        window.CyphraSettings.open(anchor, 'setup');
      } else if (message.data?.action === 'skip') dismissSetup(Services.prefs);
      else return null;
      return { dismissed: true };
    }
    if (message.name === 'Cyphra:GetHome') {
      if (!this._media) {
        this._media = window.matchMedia('(prefers-color-scheme: dark)');
        this._mediaListener = () => { try { this.sendAsyncMessage('Cyphra:HomeChanged'); } catch {} };
        this._media.addEventListener('change', this._mediaListener);
      }
      const appearance = Appearance.read(this._media.matches);
      const layout = homeLayout(appearance, cards);
      if (isPrivate) {
        layout.showPinned = false;
        layout.showLibrary = false;
      }
      // A style change can reuse the child's rendered links. Never take
      // bookmark content or a fetch limit from the requesting page.
      const retainPins = layout.showPinned && message.data?.renderedLimit === layout.maxPins
        && message.data?.newTabs === layout.openLinksInNewTabs;

      const [news, pins] = await Promise.all([
        layout.showBriefing ? News.state(cards.provider) : Promise.resolve(null),
        layout.showPinned && !retainPins ? bookmarks(layout.maxPins).catch(() => null) : Promise.resolve([]),
      ]);

      const mode = window.CyphraModes?.info().mode;
      return { cards, welcome, news, pins, retainPins, isPrivate, layout, appearance, context: {
        mode: EDITION.id !== 'home' && (mode === 'work' || mode === 'personal') ? mode : null,
        editionLabel: EDITION.id === 'public' ? '' : EDITION.organization || (EDITION.id === 'home' ? 'Home' : ''),
      } };
    }
    if (message.name === 'Cyphra:RefreshNews') {
      if (!cards.provider) return { isPrivate, error: 'Select a news provider in a normal window.' };
      try { return { news: await News.refresh({ isPrivate, provider: cards.provider }), provider: cards.provider, isPrivate }; }
      catch { return { error: 'News is unavailable. Try again later.' }; }
    }
    if (message.name === 'Cyphra:OpenLibrary') {
      // All editions share these three fixed commands. No URI or history data
      // crosses the actor boundary.
      if (isPrivate || !Appearance.read().showLibrary) return null;
      if (message.data?.kind === 'bookmarks') await window.SidebarController.toggle('viewBookmarksSidebar');
      else if (message.data?.kind === 'history') await window.SidebarController.toggle('viewHistorySidebar');
      else if (message.data?.kind === 'downloads') {
        const command = window.document.getElementById('Tools:Downloads');
        if (!command) return { opened: false };
        if (typeof command.doCommand === 'function') command.doCommand();
        else command.dispatchEvent(new window.Event('command', { bubbles: true }));
      } else return null;
      return { opened: true };
    }
    if (message.name === 'Cyphra:OpenBookmarks') {
      if (isPrivate || !Appearance.read().showPinned) return null;
      await window.SidebarController.toggle('viewBookmarksSidebar');
      return { opened: window.SidebarController.isOpen };
    }
    if (message.name === 'Cyphra:CustomizeHome') {
      const anchor = window.document.getElementById('cyphra-settings-toolbar');
      if (!anchor || !window.CyphraSettings) return { opened: false };
      window.CyphraSettings.open(anchor, 'home');
      return { opened: true };
    }
    return null;
  }

  didDestroy() {
    this._media?.removeEventListener('change', this._mediaListener);
    if (!this._appearanceObserver) return;
    for (const name of ['cyphra.home.', 'cyphra.ui.', 'browser.uidensity']) Services.prefs.removeObserver(name, this._appearanceObserver);
    this._appearanceObserver = null;
  }
}
