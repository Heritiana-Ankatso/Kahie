# Sync on this Wi-Fi (local sync, steps 1 and 2)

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
- **Browsers:** not in step 1. Step 3 lets a browser on the same Wi-Fi open the tablet's notebooks.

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

Tests: `cargo test -p nb-ffi localsync` (two devices on localhost: a change on an open page arriving in under 1.5 s with the pen's position, notebooks and edits both ways, an open page receiving changes, removed notebooks staying removed, another group refused, pairing, wrong codes).
