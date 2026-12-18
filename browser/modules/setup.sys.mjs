// One coordinator per bootstrap. The ready preference changes during startup.
const dismissed = 'cyphra.home.welcomeDismissed';
const firstRunPending = 'cyphra.home.firstRunPending';

function eligible(prefs) {
  return !prefs.prefIsLocked(dismissed) && !prefs.getBoolPref(dismissed, false);
}

export function dismissSetup(prefs) {
  if (!eligible(prefs)) return;
  prefs.setBoolPref(dismissed, true);
  if (!prefs.prefIsLocked(firstRunPending) && prefs.prefHasUserValue(firstRunPending)) prefs.clearUserPref(firstRunPending);
  prefs.savePrefFile(null);
}

export function createSetup(services, privateBrowsing) {
  const { prefs } = services;
  const existing = prefs.prefHasUserValue('cyphra.ready') || prefs.prefIsLocked('cyphra.ready');
  let opening = false;
  const pending = new WeakSet();
  return win => {
    if ((existing && !prefs.getBoolPref(firstRunPending, false)) || opening || !eligible(prefs) || privateBrowsing.isWindowPrivate(win)) return;
    if (!existing && !prefs.prefIsLocked(firstRunPending) && !prefs.getBoolPref(firstRunPending, false)) prefs.setBoolPref(firstRunPending, true);
    if (pending.has(win)) return;
    pending.add(win);
    const retryEvents = ['activate', 'focus', 'popuphidden', 'close', 'resize'];
    function schedule() {
      for (const type of retryEvents) win.removeEventListener(type, schedule, true);
      win.requestAnimationFrame(attempt);
    }
    function defer() {
      for (const type of retryEvents) win.addEventListener(type, schedule, true);
    }
    function attempt() {
      if (opening || win.closed || !win.gBrowserInit?.delayedStartupFinished ||
          privateBrowsing.isWindowPrivate(win) || !eligible(prefs)) return;
      if (services.focus.activeWindow !== win ||
          services.wm.getMostRecentWindow('navigator:browser') !== win) return defer();
      const doc = win.document;
      const anchor = doc.getElementById('cyphra-settings-toolbar');
      if (!anchor?.getClientRects().length || win.gURLBar?.view?.isOpen || doc.querySelector('dialog[open], :modal')) return defer();
      for (const popup of doc.querySelectorAll('panel, menupopup')) {
        if (popup.state === 'open' || popup.state === 'showing') return defer();
      }
      // Reserve the attempt across windows while Gecko dispatches popupshown.
      opening = true;
      const panel = doc.getElementById('cyphra-settings-panel');
      function release(event) {
        if (event && event.target !== panel && event.type !== 'unload') return;
        panel.removeEventListener('popuphidden', release);
        win.removeEventListener('unload', release);
        opening = false;
        if (!win.closed && event?.type === 'popuphidden' && eligible(prefs)) defer();
      }
      panel.addEventListener('popuphidden', release);
      win.addEventListener('unload', release);
      try {
        win.CyphraSettings.open(anchor, 'setup');
      } catch (error) {
        release();
        throw error;
      }
    }
    schedule();
  };
}
