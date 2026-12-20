// The "Kahie Extras" dialog: what the optional download contains, and download / remove.
// Kept apart from extras-store.js so that module stays free of the DOM.

import { t } from './i18n.js';
import { h, modal, toast, confirmBox } from './ui.js';
import { icon } from './icons.js';
import { extrasState, installExtras, removeExtras, formatBytes } from './extras-store.js';

const GROUPS = [['exGeometry', 'exGeometryText'], ['exPresent', 'exPresentText'], ['exPapers', 'exPapersText'], ['exComfort', 'exComfortText']];

// `onChange(installed)` runs after a successful download or removal so the app can load or drop the module.
export function openExtrasDialog(onChange = async () => {}) {
  const status = h('p', { class: 'muted', 'aria-live': 'polite' });
  const action = h('button', { class: 'btn primary', type: 'button' });
  const list = h('ul', { class: 'extras-list' }, GROUPS.map(([a, b]) => h('li', {}, h('strong', {}, t(a)), h('span', {}, t(b)))));
  let busy = false;
  const paint = () => {
    const st = extrasState();
    status.textContent = st ? t('exInstalled', formatBytes(st.bytes || 0)) : t('exNotInstalled');
    action.textContent = st ? t('exRemove') : t('exDownload');
    action.classList.toggle('primary', !st);
    action.disabled = busy;
  };
  action.addEventListener('click', async () => {
    if (busy) return;
    if (extrasState()) {
      if (!(await confirmBox(t('exConfirmRemove'), { label: t('exRemove') }))) return;
      await removeExtras();
      await onChange(false);
      toast(t('exRemoved'));
      paint();
      return;
    }
    busy = true; paint();
    let failed = false;
    try {
      await installExtras((i, n) => { status.textContent = t('exDownloading', i, n); });
      await onChange(true);
      toast(t('exReady'));
    } catch (e) {
      console.warn(e);
      failed = true;
    }
    busy = false;
    paint();
    if (failed) status.textContent = t('exFailed');
  });
  paint();
  return modal(t('extrasTitle'), h('div', { class: 'extras-dialog' },
    h('p', {}, t('extrasIntro')), list, h('div', { class: 'extras-status' }, h('span', { html: icon('download', 18) }), status), action),
  [{ label: t('exClose'), value: true }]);
}
