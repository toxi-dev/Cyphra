/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. https://mozilla.org/MPL/2.0/ */
import { applyAppearance, customHomePalette, homeGradient } from './appearance.sys.mjs';

const HOME_URI = 'resource://cyphra-home/newtab.xhtml';
const XHTML_NS = 'http://www.w3.org/1999/xhtml';
const MAX_ARTICLES_SHOWN = 8;

export class CyphraHomeChild extends JSWindowActorChild {
  async handleEvent(event) {
    const document = this.document;
    if (!event.isTrusted || !document || document.documentURI !== HOME_URI
        || this.browsingContext !== this.browsingContext.top) return;
    if (event.type === 'DOMContentLoaded') {
      if (event.target !== document || this._document === document) return;
      this._document = document;
      this._onVisible = () => {
        if (!document.hidden && document === this.document) this.refreshHome().catch(() => {});
      };
      document.addEventListener?.('visibilitychange', this._onVisible);
      if (document.hidden) return;
      try { await this.refreshHome(); } catch { this.status('Local shortcuts are unavailable.'); }
      return;
    }
    if (event.type === 'input' || event.type === 'keydown') {
      const field = document.getElementById('cyphra-pin-search');
      const row = document.getElementById('cyphra-pin-search-row');
      if (event.target !== field || row.hidden || !this._layout?.showPinned || event.isComposing) return;
      if (event.type === 'keydown') {
        if (event.key !== 'Escape' || !field.value) return;
        event.preventDefault();
        field.value = '';
      }
      this.filterPins();
      return;
    }
    if (event.type !== 'click' || event.button !== 0) return;
    const button = event.target.closest?.('button');
    if (!button || button.disabled) return;
    if (['cyphra-home-library-bookmarks', 'cyphra-home-library-history', 'cyphra-home-library-downloads'].includes(button.id)) {
      event.preventDefault();
      try { await this.sendQuery('Cyphra:OpenLibrary', { kind: button.id.slice('cyphra-home-library-'.length) }); } catch {}
    } else if (button.id === 'cyphra-home-start' || button.id === 'cyphra-home-skip') {
      event.preventDefault();
      const action = button.id === 'cyphra-home-start' ? 'start' : 'skip';
      try {
        const result = await this.sendQuery('Cyphra:Welcome', { action });
        if (result?.dismissed && this.document === document) {
          document.getElementById('cyphra-welcome').hidden = true;
          if (action === 'skip') document.getElementById('cyphra-home-customize').focus();
        }
      } catch { /* Closing page. */ }
    } else if (button.id === 'cyphra-home-customize') {
      event.preventDefault();
      try { await this.sendQuery('Cyphra:CustomizeHome'); } catch { /* Closing page. */ }
    } else if (button.id === 'cyphra-home-reload-pins' && this._layout?.showPinned) {
      event.preventDefault();
      if (this._reloadingPins) return;
      this._reloadingPins = true;
      button.setAttribute('aria-busy', 'true');
      try { await this.refreshHome(); }
      catch { this._renderedLimit = undefined; this.renderPins(null); }
      finally {
        this._reloadingPins = false;
        button.removeAttribute('aria-busy');
      }
    } else if (button.id === 'cyphra-home-bookmarks') {
      event.preventDefault();
      try { await this.sendQuery('Cyphra:OpenBookmarks'); } catch { /* Closing page. */ }
    } else if (button.id === 'cyphra-home-mail' && this._cards?.mail) {
      event.preventDefault();
      try { await this.sendQuery('Cyphra:Mail'); } catch { /* Closing page. */ }
    } else if (button.id === 'cyphra-home-weather' && this._cards?.weather && this._cards.city) {
      event.preventDefault();
      const value = document.getElementById('cyphra-weather-value');
      const city = this._cards.city;
      value.textContent = 'Loading…';
      button.disabled = true;
      try {
        const result = await this.sendQuery('Cyphra:Weather').catch(() => null);
        if (this.document !== document || this._cards.city !== city || !this._cards.weather) return;
        value.textContent = city + ' · ' + (result?.city === city && Number.isFinite(result.temperature)
          ? result.temperature + ' °C' : 'Unavailable. Try again later.');
      } finally { button.disabled = !this._cards.city; }
    } else if (button.id === 'cyphra-home-refresh') {
      event.preventDefault();
      if (this._busy || this._private || !this._cards?.provider) return;
      this._busy = true;
      button.disabled = true;
      this.status('Loading headlines…');
      try {
        const result = await this.sendQuery('Cyphra:RefreshNews');
        if (this.document !== document) return;
        if (result?.news && result.provider === this._cards.provider) this.renderNews(result.news, result.isPrivate);
        else this.status(result?.error || 'The news request failed. Try again when your connection is available.');
      } catch { this.status('The news request failed. Try again when your connection is available.'); }
      finally {
        this._busy = false;
        if (this.document === document) button.disabled = !this._cards.provider;
      }
    }
  }

  receiveMessage(message) {
    if (message.name === 'Cyphra:HomeChanged' && this._document === this.document && !this.document.hidden) {
      this.refreshHome(true).catch(() => this.status('Local preferences could not be refreshed.'));
    }
  }

  async refreshHome(preferencesOnly = false) {
    const document = this.document;
    const generation = this._generation = (this._generation || 0) + 1;
    if (!preferencesOnly) this._renderedLimit = undefined;
    const state = await this.sendQuery('Cyphra:GetHome', { renderedLimit: this._renderedLimit, newTabs: this._layout?.openLinksInNewTabs });
    if (this.document !== document || generation !== this._generation || !state) return;
    this._layout = state.layout || {};
    this._private = Boolean(state.isPrivate);
    const root = document.documentElement;
    const palette = customHomePalette(state.appearance?.backgroundColor);
    if (state.appearance) applyAppearance(document, palette ? { ...state.appearance, resolvedTheme: palette.theme } : state.appearance);
    if (palette) {
      root.setAttribute('cyphra-custom-color', '');
      root.style.setProperty('--cy-home-color', palette.color, 'important');
      root.style.setProperty('--cy-home-ink', palette.ink, 'important');
    } else {
      root.removeAttribute('cyphra-custom-color');
      root.style.removeProperty('--cy-home-color');
      root.style.removeProperty('--cy-home-ink');
    }
    const gradient = homeGradient(state.appearance?.homeGradient);
    root.toggleAttribute('cyphra-home-gradient', !!gradient);
    if (gradient) root.style.setProperty('--cy-home-gradient', gradient.css);
    else root.style.removeProperty('--cy-home-gradient');
    root.setAttribute('cyphra-home-align', state.appearance?.homeAlignment || 'center');
    root.setAttribute('cyphra-home-text', state.appearance?.homeTextSize || 'standard');
    document.querySelector('.brand').hidden = state.appearance?.showBrand === false;
    document.documentElement.setAttribute('cyphra-backdrop', state.appearance?.backdrop || 'plain');
    document.documentElement.setAttribute('cyphra-pins', state.appearance?.pinStyle || 'cards');
    document.documentElement.setAttribute('cyphra-spacing', state.appearance?.spacing || 'standard');
    document.documentElement.setAttribute('cyphra-widgets', state.appearance?.widgets || 'auto');
    this.applyLayout(state.layout);
    const cards = state.cards || {};
    const get = id => document.getElementById(id);
    get('cyphra-widget-blocked').hidden = !cards.ads;
    get('cyphra-widget-count').textContent = cards.count?.toLocaleString() ?? 'Unavailable';
    get('cyphra-widget-weather').hidden = !cards.weather;
    if (this._cards?.city !== cards.city || this._cards?.weather !== cards.weather) {
      get('cyphra-weather-value').textContent = cards.city || 'Set a city in Customize Home.';
      get('cyphra-home-weather').disabled = !cards.city;
    }
    get('cyphra-widget-mail').hidden = !cards.mail;
    get('cyphra-home-mail').textContent = 'Open ' + ({ gmail: 'Gmail', outlook: 'Outlook', proton: 'Proton Mail' }[cards.mail] || 'mail');
    get('news-heading').textContent = cards.publisher || 'News';
    get('cyphra-home-refresh').disabled = !cards.provider || this._busy;
    if (!cards.provider) get('cyphra-home-articles').replaceChildren();
    this._cards = cards;
    document.getElementById('cyphra-welcome').hidden = !state.welcome || this._private;
    const mode = state.context?.mode;
    document.getElementById('cyphra-home-context').textContent = [mode === 'work' ? 'Work profile' : mode === 'personal' ? 'Personal profile' : '', state.isPrivate ? 'Private window' : ''].filter(Boolean).join(' · ');
    const label = state.context?.editionLabel;
    document.querySelector('.brand-edition').textContent = label ? ' ' + label : '';
    if (!state.retainPins) {
      this.renderPins(state.layout?.showPinned === false ? [] : state.pins);
      this._renderedLimit = state.layout?.showPinned && Array.isArray(state.pins) ? state.layout.maxPins : undefined;
    }
    if (state.layout?.showBriefing !== false && state.news) this.renderNews(state.news, state.isPrivate);
  }

  element(name, className, text) {
    const element = this.document.createElementNS(XHTML_NS, name);
    if (className) element.className = className;
    if (text !== undefined) element.textContent = text;
    return element;
  }

  applyLayout(layout) {
    const showPinned = layout?.showPinned !== false;
    const showBriefing = layout?.showBriefing === true;

    const pinned = this.document.getElementById('cyphra-home-pinned-section');
    const briefing = (this.document.getElementById('cyphra-home-briefing-section') || this.document.getElementById('cyphra-home-news-section'));
    const grid = this.document.querySelector('.home-grid');
    this.document.getElementById('cyphra-home-search-section').hidden = layout?.showSearch === false;
    this.document.getElementById('cyphra-home-library').hidden = layout?.showLibrary === false;
    this.document.documentElement.setAttribute('cyphra-home-layout', ['wide', 'focused'].includes(layout?.layout) ? layout.layout : 'balanced');

    pinned.hidden = !showPinned;
    if (briefing) briefing.hidden = !showBriefing;
    grid.hidden = !showPinned && !showBriefing;
    grid.classList.toggle('single', showPinned !== showBriefing);
  }

  status(text) { if (this.document?.documentURI === HOME_URI) this.document.getElementById('cyphra-home-news-status')?.replaceChildren(text); }

  renderPins(pins) {
    const list = this.document.getElementById('cyphra-home-pins');
    const limit = this._layout?.maxPins || 12;
    const visible = (Array.isArray(pins) ? pins : []).slice(0, limit);
    // A cap change can leave exactly the same anchors on screen. Update the
    // counter independently without rebuilding them or taking keyboard focus.
    const count = this.document.getElementById('cyphra-pin-count');
    const label = pins === null ? '' : visible.length + ' of ' + limit;
    if (count.textContent !== label) count.textContent = label;
    // Keep the focused anchor alive across visibility and appearance updates.
    const signature = JSON.stringify([pins === null, visible, Boolean(this._layout?.openLinksInNewTabs)]);
    if (this._pinSignature === signature) return;
    list.replaceChildren();
    this._pinItems = [];
    for (const pin of visible) {
      const item = this.element('li');
      const link = this.element('a');
      link.href = pin.url;
      link.title = pin.url;
      if (this._layout?.openLinksInNewTabs) { link.target = '_blank'; link.rel = 'noopener noreferrer'; }
      const mark = this.element('span', 'pin-mark', String(pin.hostname || '').replace(/^www\./, '').slice(0, 1).toUpperCase());
      mark.setAttribute('aria-hidden', 'true');
      const copy = this.element('span', 'pin-copy');
      copy.append(this.element('span', 'pin-title', pin.title), this.element('span', 'pin-host', pin.hostname));
      link.append(mark, copy);
      item.append(link); list.append(item);
      this._pinItems.push([item, (pin.title + ' ' + pin.hostname).normalize('NFKC').toLowerCase()]);
    }
    this._pinSignature = signature;
    list.hidden = !list.children.length;
    this.document.getElementById('cyphra-pins-error').hidden = pins !== null;
    this.document.getElementById('cyphra-home-pins-empty').hidden = pins === null || Boolean(list.children.length);
    this.filterPins();
  }

  filterPins() {
    const row = this.document.getElementById('cyphra-pin-search-row');
    const field = this.document.getElementById('cyphra-pin-search');
    const status = this.document.getElementById('cyphra-pin-filter-status');
    const items = this._pinItems || [];
    row.hidden = items.length < 3;
    if (row.hidden) field.value = '';
    const query = String(field.value || '').slice(0, 96).normalize('NFKC').trim().toLowerCase();
    const words = query ? query.split(/\s+/u) : [];
    let visible = 0;
    for (const [item, label] of items) {
      item.hidden = !words.every(word => label.includes(word));
      if (!item.hidden) visible++;
    }
    const result = !query ? '' : visible ? visible + (visible === 1 ? ' match' : ' matches') : 'No pinned sites match.';
    if (status.textContent !== result) status.textContent = result;
  }

  renderNews(news, isPrivate) {
    if (!news || this.document?.documentURI !== HOME_URI) return;
    this._private = Boolean(isPrivate);
    const document = this.document;
    const list = document.getElementById('cyphra-home-articles');
    list.replaceChildren();
    for (const article of (Array.isArray(news.articles) ? news.articles : []).slice(0, this._layout?.maxHeadlines || MAX_ARTICLES_SHOWN)) {
      const item = this.element('li');
      const link = this.element('a');
      link.href = article.url;
      link.rel = 'noopener noreferrer';
      if (this._layout?.openLinksInNewTabs) link.target = '_blank';
      const meta = this.element('span', 'article-meta');
      meta.append(this.element('span', 'article-source', article.publisher));
      if (article.published) {
        const date = new Date(article.published);
        const time = this.element('time', '', date.toLocaleDateString(undefined, { month: 'short', day: 'numeric', year: 'numeric' }));
        time.dateTime = date.toISOString();
        meta.append(time);
      }
      link.append(this.element('span', 'article-title', article.title), meta);
      item.append(link); list.append(item);
    }
    list.hidden = !list.children.length;
    const refreshLabel = news.updated ? 'Refresh' : 'Load news';
    document.getElementById('cyphra-home-refresh-label').textContent = refreshLabel;
    const refresh = document.getElementById('cyphra-home-refresh');
    refresh.setAttribute('aria-label', refreshLabel);
    refresh.disabled = this._private || Boolean(this._busy || news.busy);
    refresh.title = this._private ? 'Open a normal window to refresh news.' : 'Load headlines from the selected provider.';
    const errors = document.getElementById('cyphra-home-news-errors');
    errors.textContent = (news.errors || []).map(item => `${item.source}: ${item.message}`).join(' · ');
    errors.hidden = !errors.textContent;
    if (this._private) this.status('Private window · News refresh is disabled.');
    else if (news.updated) this.status(`Last refreshed ${new Date(news.updated).toLocaleString()}`);
    else this.status('Headlines load only when you ask.');
  }

  didDestroy() {
    this._document?.removeEventListener?.('visibilitychange', this._onVisible);
    this._document = null;
  }
}
