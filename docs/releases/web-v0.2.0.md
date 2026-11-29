Kahie Web 0.2.0 — a UI/UX redesign of the offline notebook (PR #10).

**What's new**
- Inter variable font and Lucide icons, both self-hosted (OFL / ISC), so everything still works offline.
- Light / Dark / Auto theme, applied before first paint.
- New library: notebook covers, page badges, empty state, search clear button and `/` shortcut.
- Adaptive editor toolbar (one row, two rows or stacked depending on width), shortcut tooltips, always-visible Simple/Advanced toggle, keyboard-shortcuts dialog.
- Accessibility pass (WCAG 2.1 AA): contrast, menu and dialog keyboard navigation, 44px touch targets, reduced motion.
- Fix: the text tool no longer discards the box right after a click.

**Known gaps**: tooltips are native `title` (not shown on touch); width buttons scroll on narrow phones; `collect.html` not restyled.

Deploy: serve `app/web/` over HTTPS (see `app/web/README.md`). The service worker cache is `kahie-v0.2.1`.
