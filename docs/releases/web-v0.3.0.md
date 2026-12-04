Kahie Web 0.3.0.

**Changes since 0.2.0**
- Shorter *More* menu: paper and size share one dialog, and toolbar buttons are not repeated.
- The eraser erases ink only; it no longer deletes plots, images or text boxes it touches.
- The plot dialog flags a line it cannot read while you type; `Ctrl+Enter` confirms the maths and plot dialogs.
- Plot labels cut in half at the frame edge are no longer drawn.
- Readable messages, accurate accessible names, and no blank screen after a failed navigation.

Deploy: serve `app/web/` over HTTPS (see `app/web/README.md`). The service worker cache is `kahie-v0.3.0`.
