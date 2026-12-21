# UX audit and design pass (2026-12-21)

The owner's request: "use some design skills and perfect the UX. It needs to match professionally designed apps, having the
features one might desire where one desires them. It'll avoid the current many redundancies."

Method: every screen, bar, menu, dialog and settings section of the Android app on `main` (37e36a0) was read from the code
(the CI screenshots could not be downloaded from the session), and each feature's entry points were listed. The reference
is how leading tablet note apps arrange the same things (Notewise, GoodNotes, Samsung Notes, Noteshelf): one toolbar of
tools, one overflow menu grouped by what it acts on (page, notebook, view, app), a library whose *New* button holds every
way to start a notebook, a Share/Export entry that holds every export, and a Settings screen split into sections.

Rule kept throughout: **every feature stays reachable**. Where a duplicate went, the table says which place remains.

## What the audit found

| # | Problem | Where it was | Now |
|---|---|---|---|
| 1 | Settings was one long dialog of 14 headings (mode, colours, toolbar, theme, font, handwriting, pen, Extras, tutorials, crash reports, report, modules, updates), with no way to find one setting | Settings | A list of 8 sections (Pen and touch; Toolbar and colours; Appearance and language; Handwriting; Sync and backup; Kahie Extras; Modules and updates; Help and feedback), each saving on OK and coming back to the list |
| 2 | *More → Pen, touch and eraser* repeated the tool popup (nib, colour, width, partial eraser) and held three app-wide input settings | More | The dialog is gone. Nib, colour, width, eraser mode: the tool's popup on the bar (tap the selected tool), as before. Stylus side button, eraser end, one finger: **Settings → Pen and touch** |
| 3 | App language was in the notebook's menu | Library options → *Open notebook: import, export, sync…* | **Settings → Appearance and language** |
| 4 | Page scrolling (an app-wide view setting) was in the notebook's menu | same | **Settings → Appearance and language** |
| 5 | Sync server and automatic backup (both app-wide) were in the notebook's menu | same | **Settings → Sync and backup** |
| 6 | Ways to start a notebook were in three places: the *New notebook* button (blank), the library's options (*Import a PDF*), the open notebook's menu (template, `.kahie` file, join a shared one) | Library, notebook menu | All under the library's **New notebook** button: Blank notebook, From a template, From a PDF, Import a .kahie file, Join a shared notebook, New folder |
| 7 | *Import a PDF (annotate it)* in the notebook's menu did the same as *Insert → PDF pages* | Notebook menu | **Insert** (on the bar) only |
| 8 | The notebook's exports were only reachable from the library (options → open notebook's actions), not from the notebook itself; the page's exports were in the page's menu | Library, page menu | **More → Share and export** (also a shortcut tile): Send as PDF, Export as PDF, page as picture (send, PNG, SVG), Markdown, LaTeX, `.kahie` |
| 9 | The page's own menu (rename, size, templates, move, versions, deleted pages, delete) was only reachable from the page panel or the Pages screen | Page panel, Pages screen | Also **More → Page → Page options** (the same menu) |
| 10 | Focus mode and Full screen were two separate ways to clear the screen | Bar (focus), More (full screen) | One: **Focus mode** now also hides the system bars (a swipe from the edge shows them for a moment) |
| 11 | *More → Notebooks* repeated the back arrow at the top left | More | The back arrow; the tile is now **Share and export** |
| 12 | *Modules* was in More and in Settings | More, Settings | **Settings → Modules and updates** |
| 13 | Tutorials and Report a problem were each in three places (More, Settings, library menu) | More, Settings, library | **Help and feedback** (More → App, and the library's menu), which is Settings' Help section opened directly: tutorials, show the tips again, report a problem, crash reports |
| 14 | Quick toolbox set-up was a separate More entry next to *Customize toolbar* | More | Inside **Customize toolbar** (link at the top), so all toolbar customizing is in one place |
| 15 | *All tools → Writing comfort* repeated pen stabilisation (Settings → Kahie Extras) and grid snapping (Shape recognition) | All tools | **Settings → Kahie Extras** and **More → Shape recognition** |
| 16 | The library's options held the open notebook's actions, which belong to that notebook | Library options | Library options: list or grid, order, new folder. The notebook's actions: **More → This notebook → Notebook options** (rename, share for sync, save as a template) |
| 17 | Simple and Advanced modes were two different toolbars, the Advanced one repeating paper, pages, notebooks, fit, shape recognition and a *Style…* editor (exact colour and widths) found elsewhere | Settings → Mode | **One bar**, customizable (*More → Customize toolbar*, with its presets), at the top or as a side rail. Paper, Pages, Layers: More's tiles; Fit, Focus, Shape recognition: More; notebooks: the back arrow; exact colour (with its hex code) and width: the tool's popup (tap the selected tool). Chosen by the owner on 2026-12-21 |

## The More menu, by scope

Shortcuts: Pages · Paper · Layers · Share and export. Then, without repeating the bar:

- **Add**: insert tools that do not fit on the bar or were hidden from it.
- **Select and find**: the other select tool, selection actions, search (when not on the bar).
- **Page**: Page options, PDF select and PDF text (on a PDF page), Clear page.
- **This notebook**: Notebook options.
- **View**: Fit (Focus mode has its own button on the bar).
- **Tools**: hidden drawing tools, Shape recognition, All tools, Customize toolbar.
- **Presenting** (Kahie Extras).
- **Kahie**: Settings, Help and feedback.

## Not changed

- The ink, input and lasso code was not touched (other work in progress: fast ink for every tool, finger-hold lasso).
- Nothing was tried on a tablet: compiled with `ci/kt-check.sh`; the CI smoke test drives the new Settings list, the
  New notebook menu, Share and export, Help and feedback and the quick toolbox link.
