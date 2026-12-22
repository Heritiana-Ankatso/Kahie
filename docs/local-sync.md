# Sync on this Wi-Fi (local sync, steps 1 to 3)

Your own devices keep every notebook the same when they are on the same Wi-Fi: no account, no server, nothing sent to the internet. It is the optional module **Sync on this Wi-Fi** (`app/android/localsync`, see [ADR-0008](adr/0008-optional-modules.md)); the sync itself is in the Rust core (`core/crates/nb-ffi/src/localsync/`).

It sits beside the [relay](relay.md) (sharing a notebook with a code through a server you host); both can be used on the same notebook.

## Using it

1. Add the module: *Settings → Modules → Sync on this Wi-Fi*, or open *Notebooks → More → Sync on this Wi-Fi*, which offers it.
2. On the first device: *Sync on this Wi-Fi → Start with this device*.
3. On that device: *Add a device* shows a 6-digit code (valid once, for 5 minutes, 3 tries).
4. On the new device: *Sync on this Wi-Fi → Join with a code from another device*, type the code. If the devices do not find each other (some routers block discovery), also type the address shown under the code.

From then on, every notebook syncs both ways while Kahie is open on both devices and they are on the same Wi-Fi. A notebook made on one device appears on the other, in a folder of the same name. Pairing a third device from either one puts it in the same group.

*Unpair this device* stops syncing and forgets the pairing; the notebooks stay on the device.

## What syncs, and what does not (yet)

- **Syncs:** every notebook (title, sections, pages, page order, trash of pages), every page (ink, text, maths, plots, images, shapes, layers, paper), PDFs (the notebook's PDF store). Changes merge without conflicts (the same CRDT as the relay); edits made while apart are exchanged at the next meeting.
- **When:** while Kahie is open (in front) on both devices. Pages and notebooks that are open are checked every 0.15 s, so two people writing on the same page see each other's strokes a moment after each pen lift (step 2); everything else every 2 s.
- **Writing together (step 2):** while another device writes on the page you are looking at, its pen shows as a dot with the device's name, and fades 3 s after its last move. A stroke appears on the other device when it is finished (pen lifted), not while it is being drawn.
- **Library:** a notebook that arrives is put in the folder with the same path as on the other device (made if missing). Moving it to another folder later, folder colours and icons, and the library's trash stay per device.
- **Removing:** a notebook removed for good (emptied from the library's trash) on one device is not brought back by the others, but they keep their own copy.
- **Browsers (step 3):** see *Browsers on the same Wi-Fi* below.

## Browsers on the same Wi-Fi (step 3)

On the tablet: *Sync on this Wi-Fi → Open in a browser on this Wi-Fi* shows two addresses, `http://<tablet address>:<port>/k/<token>/`: one that may write, one that only looks. On any computer or phone on the same Wi-Fi, open one in a browser (nothing to install): it lists the tablet's notebooks; a page shows live, with the pens of the others (tablet, paired devices' writing reaches it through the tablet, other browsers), and with the writing link the browser writes with a pen, mouse or finger (pen, highlighter, eraser, four colours). Its strokes appear on the tablet and its paired devices a moment after each pen lift. *Stop* (or closing Kahie) ends both links; a new *Open in a browser* replaces them.

- **The tablet does every merge.** The browser holds no copy of the notebook: it sends finished strokes and erasures over a WebSocket, and the tablet sends back the page's items as they change (every 0.15 s). This is why no compiled core is needed in the browser, and why the web version (Kahie Web) is not involved: its own notebooks stay separate.
- **What the browser shows:** ink (with pressure, highlighter, dashes), text, maths as its LaTeX source, plots as a frame with their formulas, pictures, attachments as a box with the file name, the paper (lined, squared, dotted, Seyès). Not yet: PDF pages under the ink, typeset maths, drawn plots, undo in the browser (the tablet's *Undo* can undo a browser's stroke), sections and page titles.
- **Security:** the page and the WebSocket are plain HTTP on the local network. The token in the address keeps out anyone without the link, and a read-only link cannot change anything, but someone able to read the Wi-Fi's traffic could read the pages shown and the link itself. Use it on a Wi-Fi you trust, and press *Stop* when done. The page is served with a strict content security policy and stores nothing but the name typed for the session (until the tab closes).

## Security

- **Pairing:** SPAKE2 (password-authenticated key exchange) with the 6-digit code. Someone listening on the Wi-Fi cannot work out the code from what they see; a wrong guess costs one of 3 tries. Once both sides proved they used the same code, the first device sends the **group secret** (32 random bytes), encrypted.
- **Every connection:** an ephemeral X25519 exchange mixed with the group secret (HKDF-SHA256), with confirmation tags both ways, so only paired devices can connect, and a recording of a session cannot be decrypted later even if the secret leaks. Then every message is ChaCha20-Poly1305 with a counter: it cannot be read, altered, replayed or reordered.
- **On the device:** the group secret is stored encrypted with an Android Keystore key that never leaves the device.
- **Seen by others on the Wi-Fi:** that a Kahie device is there (its advertised name, e.g. the device's name), a group id (a hash, the same for all your devices), traffic sizes and times.
- **Removing a device from the group:** for now, unpair it, then start a new group (*Unpair* on every device, *Start with this device* on one, and pair the others again), so the removed device's secret no longer works.

## How it works

- Each notebook gets a **sync id** in `<notebook>/sync-id` the first time it syncs (directory names like `nb-0001` differ between devices; a notebook shared through the relay keeps its relay group). `notebooks/.localsync.json` maps ids to directories and remembers the ones removed for good.
- Devices advertise `_kahie._tcp` (Android network service discovery) with `g` = group id, `d` = device id, `n` = name, `p=1` while showing a code. Of two devices, the one with the smaller id connects.
- A connection exchanges **inventories** (every document with its CRDT version: `o/<id>` for a notebook's outline, `p/<id>/<page>` for a page), then each side sends the changes the other lacks (`updates_since`), cut into parts of 1 MiB, and repeats every 2 s, every 0.15 s for open documents (only the open copies are looked at, no file is read); inventories again every 20 s. A device that declines a document (a notebook it removed for good) says so once and is not sent it again during that connection.
- **Pens:** the app reports its pen on the page (`LocalSync.set_presence`); at most 20 positions a second go to each connected device (message 4, encrypted like the rest), and the other app draws them (`InkView.showRemotePen`).
- The app and the sync share **one open copy** of each page and notebook (`localsync/registry.rs`): each copy compacts its file into a snapshot of what it holds, so two copies would drop each other's changes.

Tests: `cargo test -p nb-ffi localsync` (a browser link: the list, a page's items, a stroke from the browser reaching the tablet's open page and the tablet's writing reaching the browser, its pen, a read-only link refused, links dead after *Stop*; two devices on localhost: a change on an open page arriving in under 1.5 s with the pen's position, notebooks and edits both ways, an open page receiving changes, removed notebooks staying removed, another group refused, pairing, wrong codes).
