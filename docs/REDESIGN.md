# The desktop redesign

The desktop app is moving to one window: a sidebar on the left, and Devices, Files, Logs, Input,
Commands and Scripts as pages inside it, instead of a toolbar over the device table and a separate window per device for
logs and files. Light theme first. This file is the design and the plan, and the tracker for both —
tick a task when it lands, and change a phase's status in the table.

The boards the design was settled on are on the
[Device Manager Redesign canvas](https://claude.ai/artifact/4P8RSqgjiRRpSu7gjUq5oH) (private to Joe).
Where this file and the canvas disagree, this file is the one that was decided.

**Out of scope for now:** Stats (deferred until everything else works), dark theme polish (its
palette keeps every key so it can follow), and the phone, which keeps its own design in
[MOBILE-UI.md](MOBILE-UI.md).

**Tables stay on [`DataTable`](UI-PORT.md#the-table-is-the-piece-with-no-shortcut).** It is the
FileExplorerKMP approach on `LazyColumn`, which only composes the rows on screen, so 50,000 log
lines cost what 50 do. No table library is added — none that runs on all three targets does what
`DataTable` already does, and a desktop-only `JTable` would mean a second log viewer.

## Status

| Phase | What ships | Status | Notes |
|---|---|---|---|
| 0 · Foundations | Light theme, one window with the sidebar, pages, shared tab strip | Done | |
| 1 · Devices | Filter chips, action bar, details panel, no-devices onboarding | Done | |
| 2 · Logs | Tabs per device, combined filters, right-click filters | In progress | Heap and key-rebuild measurements left |
| 3 · Files | Tabs per device, path bar, places, transfers | In progress | Canvas gaps, root, streaming transfers, Transfers panel left |
| 4 · Scripts | Script list, one run with every serial, results | Done | — |
| 5 · Input and Commands | Type text and Commands as pages, targeting like Scripts | Done | Not yet run against devices |
| Stats | — | Deferred | After 0–5 |

---

## The design

### The shell

```
┌────────────┬──────────────────────────────────────────────────────────────┐
│ ● ● ●      │  Devices   (All 12) (USB 5) (Wi-Fi 7)       [Search ⌘F] [⟳] [+ Connect] │
│ ▣ Device   │  ┌────────────────────────────────────────────────────────────┐ │
│   Manager  │  │ 2 selected   Mirror  Screenshot  Logs  Install …    Clear │ │
│            │  └────────────────────────────────────────────────────────────┘ │
│ ▣ Devices 12│  ┌────────────────────────────────────────────────────────────┐ │
│ ▢ Files    │  │ ☐ Name            Connection   Android  Battery  Free  …   │ │
│ ▢ Logs   ●3│  │ ☑ ● bathroom 1     ⌁ 2025…a58   13       ▓▓▓░ 64%  43.8 GB  │ │
│ ▢ Input    │  │ …                                                          │ │
│ ▢ Commands │  │                                                            │ │
│ ▢ Scripts  │  │                                                            │ │
│            │  └────────────────────────────────────────────────────────────┘ │
│ REMOTE     │  12 devices                                   Refreshed 12s ago │
│ ▢ Share  ● │                                                                 │
│ ▢ Other    │                                                                 │
│ ⚙ Settings «│                                                                │
└────────────┴──────────────────────────────────────────────────────────────┘
```

- **Sidebar**: Devices (device count), Files, Logs (how many devices are capturing, green while
  live), Input, Commands (green while a command runs), Scripts; a Remote group (Share devices, Other machines); Settings and the collapse chevron
  at the bottom, with the version under them. When the window is too short for every page, the
  pages scroll between the header and Settings, which stay put.
- **Looks like EngageAdminKMP's**: wide, a light list with the open page as a raised white card, its
  icon in the brand green, and counts in pills; collapsed, a 72 dp **dark** rail of 20 dp icons with
  their labels under them.
- **Resizable**: drag its edge between 140 and 320 dp. Under 106 — halfway between the rail and the
  minimum — it snaps to the rail, and the same drag, without letting go, brings it back out. The
  app's own icon sits at the top, and on the rail it is the expand button. Double-clicking the edge, the button by the name, or
  the logo on the rail toggles between the two. The width is remembered.
- **One window holds the pages.** Mirror, the message viewer, device details and Connect stay
  windows of their own; Logs and Files don't, and Type text and Commands aren't dialogs any more.

### Colors

Light is the default. The design's values, which `LightPalette` carries:

| Token | Light | Used for |
|---|---|---|
| page | `#FFFFFF` | page and table ground |
| sidebar | `#F4F5F7` | sidebar ground |
| sidebar border / border | `#E3E6EA` | sidebar edge, panel and table borders |
| nav selected | `#E4E7EB` | the sidebar item for the open page |
| tab idle | `#E2E5E9` | a tab that isn't open — darker than the board's `#EDEFF2`, since the open tab takes the toolbar grey under it |
| accent green | `#1F9D55` | the open tab's cap, checkboxes, switches |
| selected row | `#EAF6EE` | a selected table row (Devices, Files) |
| pill / pill border | `#E8F1FD` / `#B8D0F5` | a saved filter that's on |
| primary button | `#3DDC84` on `#0B0D11` | Connect, Run, Done |

Muted text is `#5B6470`, faint text `#646D79` — both pass 4.5:1 on white and on the sidebar.

### Tabs (Logs and Files)

One tab per device. The open tab is white, taller, bold, and capped with a 3 dp green bar; the rest
sit back in grey. The open tab joins the panel under it. Each tab has the device's mark (see
Devices below — so orange while its log streams) and a plain × whose circle only shows on hover or
focus, and its state as a tooltip — live, paused, not capturing or offline on Logs; online, in use
or offline on Files. A tab keeps capturing, and keeps its folder, while
another one is open. (Logs tabs used to badge the errors that arrived in the background; the red
count was dropped as noise.)

Tabs shrink to 120 dp and no further; the ones that don't fit go into "N more ▾", and the open tab
is always one of those showing. + is `DevicePickerButton`, the one device checklist the app has —
"Capture logs from" on Logs, "Browse files on" on Files: every device listed, Select all at the top,
ticking opens a tab and unticking closes it, and the list stays open until Done so several can be
picked. Each device has its mark, as in the device list, and resting the pointer on a server's
icon says which server. Scripts, Commands and Input use the same list for the devices they run on.

After the +, up to three chips for the devices that last had a tab on that page (`RecentDevices`,
one list for Logs and one for Files, kept across launches) — only ones online with no tab open.
Clicking one opens its tab. They use room the tabs don't need: a chip is left out before a tab
would shrink under 120 dp, and none show while tabs are in "N more".

### Devices

- Header: title, filter chips with counts (All, then the problems: Needs attention, Not charging,
  Low battery, Low storage, Not responding — each with a red or amber dot, and shown only while it
  would narrow the list; then a chip per OS version and per Custom 1 / Custom 2 value that two or
  more devices share), search (start typing; Escape clears it), refresh,
  Connect. Search highlights the matching text in the list and on the icons rather than filtering.
- Selection bar: a hint with nothing selected; with a selection, its count and Mirror, Screenshot,
  Record, Logs, Install, Type text, Terminal, Run script, Clear. Logs and Run script take the
  selection to their page.
- Name column carries the device's **mark**: a dot, green online, grey offline, yellow
  unauthorized ("accept the prompt on the device" in place of the model), **orange while it's in
  use** — a command running on it, a mirror (built-in or scrcpy) open on it, or its log streaming
  (`DeviceActivity`, merged with `DeviceManager.busy` by `rememberBusy`). A device read through a
  Device Manager server has the server icon in that colour instead, and its tile has the same icon
  in place of the lit earpiece; the name's tooltip says which server. The mark is one composable,
  `DeviceStateMark`, and the pickers, the Logs and Files tabs and the menu-bar popup all draw it. The Server column (hidden by default) names it, and sorts by it.
- A Details toggle beside List / Icons opens a 300 dp details panel: screen preview (click to
  mirror), every property the device reports (a click copies one), storage, Restart and
  Disconnect. It replaces the Device Details window. Its actions are the selection bar's.
- Comfortable (two-line) or compact (one-line, 36 dp) rows — compact is for the 45-device rig.
- **List or Icons**, from a toggle beside the search box (or View › as List / as Icons), kept in
  `AppPref.DEVICES_VIEW`. Icons is `DeviceGrid`, designed on the
  [Device Grid Detail Levels](https://claude.ai/artifact/XG77m5K4RYiYFq4KtS7fXZ) page (private to Joe):
  a phone outline per device, its earpiece lit in the state colour. Down the screen: the name in
  bold and the model, one line each; then one line per detail, each behind its own icon (drawn from
  `GlyphPaths` in `PathIcon.kt`, the Android robot from the app's PNGs): the serial cut to the
  shortest ending no other device on screen has (what tells the 43 Pixel 3a apart), the Android
  version, the phone number, carrier, IMEI, and custom fields. Battery over storage is one outlined
  panel pinned to the bottom, each row an icon and its figure over a fill. A device that has no
  battery (`Device.hasBattery`, from `dumpsys battery`'s `present: false`) shows the storage row
  alone. The lines sit in a
  `FitColumn`, which leaves off whole lines that don't fit rather than pushing the panel off.
- The tile adds lines by height (`Tier` in `DeviceGrid`): XS name, serial and the panel; S (130 dp)
  + model, Android, phone, and Custom 2 or Custom 1 when it differs between devices of the same
  name; M (200) + carrier, IMEI and the storage total; L (280) + both custom fields. Uptime,
  connection, SDK and timezone are left to the details panel. No screen preview at any size.
- **Fit**: `AppPref.DEVICES_ICON_SIZE` is 0 by default, and while it is, the grid picks the largest
  height (96–480 dp) at which every device fits without scrolling — again as devices come and go
  and as the window is resized. Dragging the status bar's slider saves that size and ends Fit; the
  Fit button beside it starts it again.
- The grid shares the table's selection, click and key semantics, menu and drop target; nothing
  in it polls a device, so 45 tiles cost no more adb than 45 rows.
- ⌘1 to ⌘6 (View › Devices, Files, Logs, Input, Commands, Scripts) bring that page up from any page,
  as it was left.
- ⌘F puts the keyboard in the page's search box — Devices, Files and Logs.
- **No devices connected** shows three cards — USB steps, Wi-Fi pairing with the QR, another
  computer by address and token — over the adb server's status, Restart adb, and a help link. One
  device looks exactly like many.

### Logs

- **Search never filters; Filter does.** Two boxes side by side, half the space each. Search
  highlights: a hit is only useful with the lines around it. Filter takes a filter expression and
  hides what doesn't match, ANDed with the level and the pills. (Dropped on 10/30 in favour
  of search alone; back on 11/16 because a pill is too many clicks for a filter you're still
  shaping.)
- Row 1: search this tab (`text`, `tag:`, `app:`) with its match count (3 of 41) and ↑ ↓ — Enter /
  ⇧Enter in the box, ⌘G / ⇧⌘G anywhere — and **Save as filter** inside it once something is typed,
  which is how a search becomes a filter. Beside it the filter box, with ✕ and its own Save as
  filter, which turns it into a pill and empties the box. Clicking a box's own icon — the magnifier, the funnel — opens a panel of the
  syntax it takes. Then Level ≥ as one button — the level's letter in its colour, clicked for a menu of V D I W E (five buttons until 11/16, when the boxes needed the width);
  Pause (keeps reading, stops showing) and Save…, icons only with their names as tooltips; and ⋯ for Clear log, Horizontal scrolling and text
  size. The Tooltip and Auto-scroll switches are on the right of the status line.
- The table clips rather than ellipsizes; Date and App lose their start, not their end, and Thread
  shows `-` for the main thread. Horizontal scrolling off makes the message column end at the edge.
- Row 2: "Filters", then the filters that are on as pills joined by AND — a saved one counts its
  rules, a quick one reads as words (`tag is not "Choreographer"`) — or "None on this tab"; + Add
  filter; Clear filters on the right, which leaves the level alone.
- Add filter: saved filters as a checklist with their rules under each, edit, delete, New filter. Ticking
  several combines them — a line has to pass every one.
- Filter editor: a name, "match **All / Any** of these rules", rule rows of where / and / or ·
  column · condition · value (is, is not, contains, does not contain, starts with, ends with), + Add
  rule, and a summary — the filter in words, its count on its own and combined with the filters
  already on, by name. Save and turn on for a new filter. An App rule's ▾ lists the apps in the log.
- Right-click a cell: Show only / Hide that value for the clicked column, New filter from this…,
  Copy value, Copy line (Time offers only the copies). Show only and Hide add a **dashed** pill that
  applies to this tab and isn't saved; clicking it saves it. Right-clicking inside a selection of
  several lines offers only Copy N lines and View N lines — the cell items are about one line.
- ⌘C copies the selected lines, ⇧⌘V opens them in the message viewer (one line opens as its message;
  several as whole lines, date and tag included). Both stand aside while a text field has focus.
- Search, the filter box, level, which filters are on and the quick filters are per tab; saved
  filters are shared. A new tab starts with the level and the filters last switched on in any tab,
  kept across launches (`AppPref.LOGS_LEVEL_FLOOR`, `LOGS_SELECTED_FILTERS`); search, the filter box
  and quick filters start empty.

### Files

- Header: the title and the tabs, on one row.
- Under the tabs, a card joined to the open tab and inset by the gutter, holding two rows. First:
  filter this folder, Hidden files and Root as switches, refresh, New folder, Upload…. Second, the
  selection bar — "N selected · size", then Download, Install
  when any APK is selected, Rename for exactly one item, Copy path, and Delete in red — or, with
  nothing selected, the hint that files dragged in upload into this folder.
- Places and the table are two cards side by side. Places: Internal storage, Download, Camera,
  Screenshots, Pictures, App data, Temp (adb) for `/data/local/tmp`, device root, and the open
  device's free space.
- Path bar heading the table card, over the column headers, as a file manager has it: Up, the
  path as clickable crumbs, a pencil to type a path (or ⌘L / ⇧⌘G) with the matching folders
  listed under it, Copy path, and the bookmark toggle — the
  [Files · Path Bar canvas](https://claude.ai/artifact/7RxgBCQdk1cq14WbBnApUY).
- Table: Name (folder or file-type icon; folders semibold, dot-files muted), Size ("—" for a
  folder), Modified, and Permissions in root mode. No tick boxes — a row's tint is the selection.
- An empty folder says so, and that files dropped there upload into it.
- Dropping files covers the table with a dashed outline naming the folder and the device;
  a Transfers panel under the table lists each upload and download with progress, speed or state,
  and cancel or show-in-Finder.
- Status line: the item count and selection, then the device and whether it's browsed as shell or
  root.
- **Folder sizes** switch beside Hidden files: each folder's Size is its `du`, filled in one folder
  at a time, and the Size column then sorts folders by it.
- **Storage** and **Apps** in Places, under the folders — options A and C of the
  [Files · Storage Analyzer canvas](https://claude.ai/artifact/A7BfTXnAqFb4zony6s2gKY). Storage:
  used of total over a bar split by kind, then **Where it is** (a row per kind, opening its folder or
  Apps) beside **Free up space** (Trash, App caches, Large files, Unused apps, Installers, adb temp
  files — each with its size and Empty, Clear or Review). **Free up space…** opens one review list
  of all of them: safe ones ticked, files and apps not, with Select all above. Apps: chips (All, Installed, System, Unused
  90 days, Over 1 GB), a filter, Clear all app caches; the table is the package, App size, Data,
  Cache, Total, Last used; the bar and a row's menu Clear cache, Archive (Android 15), Uninstall,
  Download APK, and in the menu Clear data, Force stop, Show app files.

### Scripts

- Scripts are the `.sh` and `.bat` files in `~/.device_manager`, the same folder the Swing app uses,
  named from the file (underscores to spaces), each with its last run's result.
- A script runs **once per device, with that device's serial as `$1`** — not once with every serial,
  as the Swing app does. That is what gives each device its own result.
- Runs on: the chosen devices as chips and a + that opens the shared device checklist (Select all
  included). There is no "All" — the devices are always picked. Nothing is chosen until someone
  picks; a note counts chosen devices that aren't ready and are skipped.
- Read-only listing with line numbers; Open in editor, Show folder, New script.
- Results: a row per device — running, done or failed, exit code, time, last line — and that device's
  full output under the table. Run again on failed.

### Input and Commands

Both were the Swing app's windows (`InputScreen`, one per device, and `CommandScreen`) and then
dialogs here. As pages they sit with Scripts — the three things that act on many devices at once —
and **target devices the same way**: "Runs on" (Input: "Types on") with chips and the shared + device
checklist — always an explicit choice, starting empty, of which the devices ready when the action
starts are the ones acted on. Type text and Commands on the Devices selection bar, ⌘I, and a row's
Run command… arrive with those devices chosen. Each page keeps its own choice.

After the +, up to three chips for the devices last chosen on that page (`RecentDevices.input` and
`.commands`, kept across launches, like Logs' and Files') — only ready ones not already chosen.
Clicking one adds it.

```
Input                                          Commands
Types on (Pixel 9 ×) (S21 ×) +                 ┌ Saved ──────────┐ Runs on (Pixel 9 ×) +
┌──────────────────────────────────────────┐   │ Battery       ✎🗑│ adb shell [dumpsys battery ] [Save…] [▶ Run]
│ Text to type                             │   │ dumpsys battery │ ┌ Results · dumpsys battery ── Run again on failed ┐
│ [________________________________] [Send]│   │ COMMANDS.TXT    │ │ Device  State  Exit  Time  Last line             │
│ ☐ Password        hello · sent to 12 of 12│   │ clear app       │ │ ...                                               │
│ Keys  Back Home Recents  Enter Tab Delete │   │ RECENT          │ ├───────────────────────────────────────────────────┤
│       Esc  ← ↑ ↓ →  Power Wake Vol− Vol+  │   │ getprop ro.b…  🗑│ │ Output · bathroom 2                              │
└──────────────────────────────────────────┘   └─────────────────┘ └───────────────────────────────────────────────────┘
┌ Recent ── Click to edit · double-click ──┐
│ https://example.com                    🗑 │
│ 👁 ••••••••                             🗑 │
└──────────────────────────────────────────┘
```

**Input**
- One field and Send; Enter sends. **An empty field sends the Enter key**, as the Swing window did,
  so a form can be typed into and submitted without leaving the keyboard. The field clears after a
  send and keeps focus.
- **Password** shows dots in the field and in Recent. Recent still keeps the text (the Swing app
  did the same) — it's a convenience for test logins, not a vault.
- Keys, in groups: Back, Home, Recents · Enter, Tab, Delete, Esc · the four arrows · Power, Wake,
  Vol −, Vol +.
- Recent: the last 20, newest first. Click puts one back in the field (with its Password state),
  double-click sends it, 🗑 forgets it.
- One status line for the last send: "hello · sent to 11 of 12 devices · 1 failed". Typing has no
  per-device output worth a table.

**Commands**
- `adb shell` before the field, so it's clear what a command runs through; a pasted `adb shell …`
  has the prefix taken off (the Swing app's `santizeCommand`).
- The list down the left: **Saved** (named, ✎ rename and 🗑 on hover), **commands.txt** (the Swing
  app's `name = command` file in `~/.device_manager`, read-only and re-read each visit), **Recent**
  (the last 10 run). Click loads the command into the field, double-click runs it.
- **Save…** names the command in the field; loaded from a saved one, it offers that name, so editing
  and saving replaces it. The old Custom Commands dialog is gone.
- Runs **once per device, with a row each** — the Scripts results table: state, exit code, time,
  last line, and the clicked device's output under it; Run again on failed; Stop. The Swing app
  joined every device's output into one message.
- The exit code is real: the command is followed by `echo` of `$?` on a line of its own, since
  neither `exec:` nor a remote server's `/api/execute` returns one. A command that ends the shell
  itself (`exit 3`) has no code and counts as done. A transport whose `supportsMultilineShell` is
  false gets the command alone and shows no code: a Swing server's `/api/execute` splits the text on
  spaces, so the `echo` line would be glued onto the command's last word (`dumpsys battery\necho`).
- Only the last run is kept, in memory. Saved commands also stay on a device row's menu.

---

## The plan

### Phase 0 — Foundations

- [x] **Light palette from the design** — the shell's tokens in `LightPalette`, matching keys in
  `DarkPalette`.
- [x] **Light by default** — `AppPref.THEME` (light / dark / system), default light; today the theme
  followed the OS.
- [x] **App shell** — `ui/shell/AppShell.kt`: sidebar and page. The desktop branch of `App.kt` calls
  it; the phone path is untouched.
- [x] **Sidebar** — Devices, Files, Logs with their counts, and Scripts on desktop; Share (opens
  Share Devices, with a green dot while it runs) and Settings at the bottom. The Remote group joins when its page
  exists.
- [x] **Resizable sidebar** — 140–320 dp, snaps to a 72 dp dark rail under 106 and back out in the same
  drag; double-click, the collapse button or the rail's logo toggles; width in `AppPref.SIDEBAR_WIDTH`.
- [x] **Pages** — `manager/PageManager.kt`: a `Page` enum, a `ShellState` per window, and
  `PageManager` routing "logs for this device" to the window it belongs in.
- [x] **Windows become pages** — `WindowManager.openLogs` / `openFiles` open a tab in the shell;
  the Logs and Files windows are gone.
- [x] **Device tab strip** — `ui/components/DeviceTabStrip.kt`, used by Logs and Files. Tabs keep
  their stream and their folder in the background. The strip shares the page title's row
  (`TabbedPageHeader` in `ui/shell/AppShell.kt`) — everything below it belongs to one tab, so the
  title doesn't get a row of its own.
- [x] **Selection bar, chips, primary and outlined buttons** — with Phase 1, their first user
  (`ui/screen/DeviceHeader.kt`). `FilterPill` and `SegmentedToggle` wait for Logs and Scripts.
- [x] **Docs and strings** — this file, [UI-PORT.md](UI-PORT.md)'s shell section, `strings.xml`.

### Phase 1 — Devices

- [x] Header with filter chips, search, refresh, Connect.
- [x] Selection bar — Mirror, Screenshot, Logs, Files, Install, Type text, Commands, Details; Logs
  opens a tab per selected device. (Record waits for a screen-record action; Run script for Phase 4.)
- [x] Status dot in the Name column, model under the name; unauthorized says what to do.
- [x] Selected rows are a green tint under their own text (every `DataTable`).
- [x] Details panel — opened by the Details toggle beside List / Icons; follows the lead selection
  while open, scrolling back to the top for each device. Every property the Device Details window
  had (that window is gone — a row's Device Details opens the panel instead), each
  copied by a click; storage bar; Restart and Disconnect (wireless) as icon buttons. No action
  tiles, since the selection bar above already has them all.
- [x] The panel's screen preview — a one-shot `screencap` every 10s while the panel shows it, not the
  mirror's poll; a click opens the mirror. Skips the capture while the screen is off, keeps a
  fixed-height frame from the start, and shows the last still per device while the next loads; a
  refresh button in its corner asks for one now.
- [x] Comfortable / compact rows — `AppPref.DEVICES_COMPACT`, in Settings › Device list.
- [x] No-devices onboarding — USB steps, Wi-Fi (opens Connect), another computer (opens the remote servers dialog), adb server.
  The pairing QR stays in the Connect window rather than being drawn here as well.
- [x] Status bar: version and heap, what's happening or History, refreshed N ago, then count (or
  selected / shown). Version and History highlight on hover; History is a filterable table with
  each line's detail on double-click.
- [x] ~~Tick boxes in each Name cell and a select-all in the header~~ — removed 10/30; the row's
  selected tint is the selection.
- [x] A file dragged in rings the devices it would reach: the whole selection if several, else the
  row under the pointer.
- [x] The table looks like EngageAdminKMP's — pale 38dp header, 12sp semibold titles, chevron sort,
  13sp rows, full-width stripes and row rules, no tiled background (every `DataTable`).
- [x] Icon view — `DeviceGrid`, the List / Icons toggle and the status bar's size slider; ⌘1 for
  the page.
- [x] Icon view tiers, serial endings and the battery/storage panel; Fit until the slider is dragged.
- [x] A selected tile colours the phone's frame (accent) and bezel (a tint of it), not the tile
  behind it; grey when the window isn't focused.
- [x] Remove the toolbar — every action has a new home: Connect and refresh in the header, Settings
  in the sidebar, the rest in the selection bar and the row's menu.

### Phase 2 — Logs

- [x] Per-tab state: search, level, filters on, quick filters, scroll, auto-scroll (`LogsView`).
- [x] ~~Error badge on background tabs (`LogsSource.errors`)~~ — removed 10/30 at Joe's ask.
- [x] Filter bar — pills joined by AND, + Add filter, Clear filters — replacing the filter list
  down the left.
- [x] Add filter checklist; New filter… opens today's editor.
- [x] The editor's All / Any and its live count, alone and with the tab's other filters.
- [x] Any is `||` in the expression rather than a flag on `LogFilter`, so a quick filter and a
  tooltip say it too; `&&` binds tighter, and saved `&&` expressions read as they are.
- [x] Level buttons replace the built-in "Log Level …+" filters. (Nothing to migrate: which filters
  were on was never saved.)
- [x] Right-click Show only / Hide / New filter from this… on tag and app; level floor on level.
  Quick filters are dashed pills; clicking one saves it.
- [ ] Measure heap with 5 and 10 tabs at `LOGS_MAX_LINES`; cap background tabs if it needs it.
- [ ] Profile `DataTable`'s per-batch key rebuild (`rows.map(rowKey)`) on a busy device; move the
  key list into `LogsSource` only if it shows up.

Matching the canvas — the gaps found on 10/30:

- [x] **Search vs. filter** — one search box that highlights; the filter-this-tab box goes (back
  on 11/16, beside search — see Logs above). Match
  count and ↑ ↓, Enter / ⇧Enter, ⌘G / ⇧⌘G; `tag:` and `app:` (by process name) in search; Save as
  filter inside the box.
- [x] **Row 1** — Level ≥ in each level's colour; Pause / Resume and Save… as labelled buttons (icons only since 11/16); ⋯
  for Clear log, Horizontal scrolling and text size; Tooltip and Auto-scroll as switches on the
  status line. Pause keeps the
  stream and the buffer running and stops publishing (`LogsSource.paused`); Stop is gone.
- [x] **Row 2** — "Filters" label, "None on this tab", a saved pill's rule count, quick pills in
  words; Clear filters no longer resets the level.
- [x] **Add filter popover** — a panel rather than a menu: header and hint, checkboxes with each
  filter's rules under its name, ✎ and 🗑 per row, New filter and Done; stays open while ticking.
- [x] **Editor** — where / and / or before each rule, + Add rule, a summary box naming the filters
  it combines with, Save and turn on; eight conditions, each test followed by its negation. Delete lives in the
  Add filter panel; an App rule picks from the apps in the log.
- [x] **Right-click** — a heading (`TAG · Choreographer`); Show only / Hide lines containing this on
  Message; Copy the clicked column's value; filters first, then copies; Time offers only copies.
- [x] **Tabs** — the device's mark, with live / paused / offline as a tooltip; + as a "Capture logs
  from" checklist with Select all; a minimum tab width and a "N more" menu past it, so 45 tabs stay readable.
- [x] **Layout** — the controls as a card joined to the open tab and the table in its own card,
  both inset by the gutter; error and warning rows tinted; the status bar a plain line (N of M lines
  · filters on, and "Paused" or "Not capturing"). The device name, devices capturing and lines/s
  were dropped 10/30: the tab already names the device, and the other two were noise.

### Phase 3 — Files

- [x] Path bar (crumbs, copy, type a path), places, free space.
- [ ] Permissions in root mode. (File-type icons are the ones the table already had.)
- [x] Selection bar — Download, Copy Path, Install, Rename, Delete. New folder and Rename are
  `mkdir`/`mv` through `DeviceManager.runCommand`, as Delete already was.
- [x] Hidden files switch (`AppPref.FILES_SHOW_HIDDEN`), and Filter this folder.
- [ ] Root switch; root through `su -c`, disabled where it doesn't work — listing needs `ls` over a
  shell instead of sync, which is its own change.
- [ ] Streaming `pull` / `push` with progress — `AdbSync` already chunks; today's `pullFile` /
  `pushFile` hold the whole file in a `ByteArray`. Pull progress is done (12/01): `pullFile` takes
  an `onProgress` of bytes so far, and a batch of files moves the bar by bytes against the listed
  sizes. Folder downloads still step per file (`find` gives no sizes), a server's progress covers
  only the server-to-here leg, and push has none yet.
- [x] Drag-and-drop upload into the open folder (`fileDropTarget`), Upload… picker — whole files in
  memory until the streaming item lands.
- [ ] Transfers panel.
- [x] Folder sizes switch (`AppPref.FILES_FOLDER_SIZES`).
- [x] Storage view, its review dialog, and the Apps view (`StorageAnalyzer`, `StorageScreen.kt`).
  Not yet run against a device.

Matching the canvas — the gaps found on 10/30:

- [x] **Layout** — toolbar row and selection bar as one card joined to the open tab, inset by the
  gutter (`Modifier.joinedCard`, there for Logs to use too); Places and the table as separate
  cards; the status bar a plain line in three slots (12/01): N items · N selected on the left;
  toasts and `StatusManager` events centred, laid over the rest; on the right "Saved to
  <folder>", replaced by a running transfer's progress (an event posted with `transfer = true`)
  until the Transfers panel has a row to say it in.
- [x] **Toolbar row** — Hidden files as a switch, not a checkbox.
- [x] **Path bar** (12/01) — moved out of the card under the tab to head the table card, with a
  pencil and ⌘L / ⇧⌘G to type a path and its folders suggested as it's typed.
- [x] **Selection bar** — "N selected · size"; Install for any APKs in the selection, one after
  another; order Download, Install, Rename, Copy path, Delete, with Delete in red.
- [x] **Table** — Date becomes Modified, as "Oct 27, 10:42 AM" (a past year shows the year); "—"
  for a folder's size; folders semibold; dot-files muted; icons for images and video. Archives
  keep the plain file icon — there's no artwork for one.
- [x] **Empty folder** — "This folder is empty" and that dropped files upload into it.
- [x] **Drop** — a dashed overlay over the table: "Drop to upload into `path` on device". No file
  count: the drop target only learns the files when they land.
- [x] **Places** — `/data/local/tmp` labelled Temp (adb). Screenshots stays
  `/sdcard/Pictures/Screenshots` (the canvas's `DCIM/Screenshots` is Samsung's).
- [x] **Tabs** — "Browse files on" over the + checklist, the same one Logs uses;
  the mark's state as a tooltip. `DeviceTabStrip` is shared with Logs, so this lands with the Logs
  tab work.

### Phase 4 — Scripts

- [x] `expect` `ScriptHost` — host process, streamed output, exit code; desktop `actual`, the page
  hidden on Android and iOS.
- [x] adb on the script's `PATH` — the app has no adb of its own, so the usual SDK and Homebrew
  folders go in front; `ANDROID_ADB_SERVER_ADDRESS` follows a remote adb server.
- [x] Script list, read-only view, Open in editor, Show folder, New script (a starter template).
- [x] Runs on: an All devices pill (the start), or chosen devices from the shared + checklist; the
  script runs once with every serial as `$1 $2 …`, the Swing app's way.
- [x] Results row and output, Run again on failed; last run kept per script in `StorageManager`.
- [x] Run script from the Devices selection bar.

---

### Phase 5 — Input and Commands

- [x] `Page.INPUT` and `Page.COMMANDS` in the sidebar, between Logs and Scripts; Commands shows the
  live dot while a run is going.
- [x] Scripts' Runs on and results table moved to `ui/components/RunTargets.kt` and `RunResults.kt`
  for all three pages.
- [x] `InputManager` — text and keys to every target, 8 at a time; Recent as JSON (`RecentInput`
  with its Password flag), reading the dialog's old one-string-a-line format once.
- [x] `CommandManager` — per-device runs, 8 at a time, exit code from an echoed marker, Recent;
  `CommandStore.fromFile` reads `commands.txt`.
- [x] The Type text dialog and the Custom Commands dialog are gone; the selection bar, ⌘I, the
  details panel and a row's menu (Run command…) open the pages.
- [ ] Run on the rig: 45 devices at 8 in parallel for both, and whether Input wants a higher cap —
  `input text` is quicker than most commands.

## Open decisions

- [ ] Do Logs or Files ever open as a window again (a second monitor)? The plan says no; a "pop out"
  could come later.
- [ ] Does double-clicking a device open a full device page, or is the details panel enough?
- [ ] How many log tabs at once? Decide after the Phase 2 heap measurement.
- [ ] How many scripts run at once? 8 to start.

## Risks

- **Memory with many log tabs** — each can hold 50,000 lines plus the hold budget. Phase 2 measures it.
- **Toolbar actions going missing** — the toolbar only goes once each action has a new home.
- **Scripts written for the Swing app** expect every serial at once. The Scripts page says so once,
  and New script offers a template that loops over `$@` for anyone who wants the old behaviour.
- **Root varies by device** — detected once per device; the switch is disabled where it fails.

## Done means

1. It compiles on every target it touches — desktop, Android and iOS for anything in `commonMain`.
2. `CHANGES.txt` has its line.
3. The `docs/` file for the area says what is true now.
4. It comes with a what-to-test list, and says which parts weren't verified.
