# Porting the UI

How the Swing app's screens become Compose ones, starting with the device list.
[PORT-PLAN.md](PORT-PLAN.md) covers what has already come across;
[ADB-TRANSPORTS.md](ADB-TRANSPORTS.md) covers how devices are reached.

**This is the desktop.** The phone is a different screen rather than the same one at a narrower
width — the desktop is a data table someone watches 45 rows in, the phone is a list someone taps one
row in — and it has [MOBILE-UI.md](MOBILE-UI.md) to itself. They share the model, the transports and
the actions, and almost none of the layout.

---

## The shell

The desktop is **one window**: a sidebar, and the page it has picked — Devices, Files, Logs, Input,
Commands or Scripts. Logs and Files used to be a window per device; they are pages now, with a tab per
device. Type text and Commands were dialogs; they are pages too. Mirror, device details, Connect and
the message viewer are still windows of their own. The design and the rest of
the plan are in [REDESIGN.md](REDESIGN.md).

| Piece | Where | What it does |
|---|---|---|
| `AppShell` | `ui/shell/AppShell.kt` | The sidebar and the page; the desktop branch of `App` |
| `ShellState` | `manager/PageManager.kt` | One per window: the page, the open log and file tabs |
| `PageManager` | `manager/PageManager.kt` | Sends "logs for this device" to the window last in front |
| `DeviceTabStrip` | `ui/components/DeviceTabStrip.kt` | The tabs over Logs and Files: a status dot per tab, "N more" past the 120 dp minimum, and + as the shared device checklist |
| `DevicePickerButton` | `ui/components/DevicePicker.kt` | The + device checklist with Select all — Logs and Files tabs, and Runs on for Scripts, Commands and Input |

**A tab's stream belongs to the window, not to the tab's composable.** `ShellState` starts each
`LogsSource` on the window's scope and hands it to `LogsScreen` as `owned`, so opening another tab
doesn't stop the first one's log — it is still filling its buffer when you come back. `ExploreScreen`
takes its `FileBrowser` the same way, which is what keeps a tab's folder. What a tab does *not* keep
yet is the screen's own state — its scroll, its filters — because the screen is re-created per tab;
that is Phase 2 of the redesign. Closing a tab, or the window, is what stops a stream.

**Requests with no window go to the last one in front.** `WindowManager.openLogs` / `openFiles` are
called from places that belong to no window — the tray most of all — so `PageManager` keeps the
windows' shells in the order they were last focused. With none open it opens a device-list window and
hands it the request once its shell registers.

**The sidebar is EngageAdminKMP's.** Wide, it is a light list — the open page a raised white card
with its icon in the brand green, counts in pills, a collapse button by the name. Collapsed, it is a
72dp **dark** rail of icons with their labels under them, and the logo expands it again. The logo is
the app's own icon, `drawable/app_logo.png` — a 256px cut of `resources/images/logo.png` that
`scripts/generate-icons.sh` writes along with the launcher icons.

**The sidebar's width is stored raw.** Under 106dp — halfway between the 72dp rail and the 140dp
minimum, EngageAdminKMP's number — it is the rail; anything else is clamped to 140–320dp. Storing what the drag left rather than the clamped value is what lets one drag go into the
rail and back out again without letting go.

**The drag is watched from the row that holds both panes, not from a handle on the edge**
(`Modifier.sidebarEdge`). The edge moves: a handle that is itself being dragged reads the pointer in
its own coordinates, and when the sidebar snaps to the rail the handle jumps 150dp under a pointer
that hasn't moved — which reads as a 150dp drag, and is why the first version could drag into the
rail and never back out. The row doesn't move, so the edge simply follows the pointer. A press there
that doesn't travel is a click, and two of them toggle the rail.

**Light by default.** `AppPref.THEME` is light, dark or the OS's; the app used to follow the OS, and
the redesign was drawn light-first. The shell's tokens — sidebar, its border, the selected item, the
idle tab, the green tab cap — are in both palettes, so dark still works, unpolished.

## The desktop device screen

The Devices page, as the redesign has it (`ui/screen/DeviceScreen.kt`, with its header and selection
bar in `DeviceHeader.kt`):

```
┌────────────────────────────────────────────────────────────────────────┐
│ Devices (All 12)(•Needs attention 2)(•Low battery 1)   [Search] [⟳] [+ Connect] │  header
│ ┌────────────────────────────────────────────────────────────────────┐ │
│ │ 2 selected  Mirror Screenshot Logs Files Install Type text …  Clear│ │  selection bar
│ └────────────────────────────────────────────────────────────────────┘ │
│ ┌────────────────────────────────────────────────────────────────────┐ │
│ │ Name ▲          │ Serial     │ Battery │ OS │ Free │ Carrier │ …   │ │  sortable header
│ │ ● bathroom 2     adb-2025…   T26-EEA   [▓▓▓]⚡   13   42.8G       │ │  name over model
│ │   T26-EEA                                                          │ │
│ └────────────────────────────────────────────────────────────────────┘ │
│ v1.0.0 17M                 History       Refreshed 12s ago  7 devices │  status bar
└────────────────────────────────────────────────────────────────────────┘
```

**Header** — the title, filter chips (names only, no counts), search (just start typing), refresh and
Connect. The Swing toolbar is gone: Settings is in the sidebar, and everything that acts on a device
is in the selection bar, the row's menu, or both. As the window narrows the chips give up their width
first, then the search box shrinks, then the title; Connect is always whole and on one line.

**Chips** count problems, so the row reads as the desk's health — on a good day it's All on its own.
Past All: Needs attention (offline, unauthorized, booting; red dot), Not charging (USB, battery read,
drawing no power — a bad hub port), Low battery (≤ 20%), Low storage (≥ 90% used) and Not responding
(online but unheard from for three details-refresh cycles), each with an amber dot. Not responding
leaves out a server's devices: their last-heard time is the server's own read, on its schedule and
clock — a Swing server reads details hourly, so every one of its devices would count within minutes. A chip shows only
while it would narrow the list — not at 0, and not when it matches every device — except the one
that's on. How a device is connected is a column to sort by, not a chip.

After a rule, **group chips**: one per OS version ("Android 14 12", newest first), one per Custom 1
or Custom 2 value (behind a tag icon, A to Z), and one per value of each custom column on show
("Inventory 3.4.1 6", behind a tag; app versions newest first, properties A to Z with numbers as
numbers) that more than one device shares and not every device does — `groupChips` in
`DeviceHeader.kt`. They follow the same keep-the-one-that's-on rule, and the
row scrolls sideways when they outgrow it.

**Search** highlights, it doesn't filter — the same rule as the log. Every device stays where it is
and the matching text in its cells, or on its tile in the icon view, is marked yellow; only the
chips take devices away, so the rows don't reshuffle under the pointer as a name is typed. Typing
anywhere on the page starts a search (any printable key with no ⌘/⌥, except a leading space) and
moves focus to the box, and Escape clears it — an empty box lets Escape through to clear the
selection. That takes over the table's and the grid's type-to-select on this page. The search
reaches the cells through `LocalSearch` (`Highlight.kt`) rather than a parameter on every layer, and
the box holds a `TextFieldValue` so text typed from outside it leaves the caret at the end.

**Selection bar** — a hint with nothing selected; with a selection, its count and Mirror, Screenshot,
Logs, Files, Install, Type text, Commands, Run script (desktop) and Details. They act on the selected
devices that are **ready**, so one offline device in a selection of ten doesn't stop the other nine;
Logs opens a tab per device in the Logs page; Type text, Commands and Run script open Input,
Commands and Scripts with them chosen. Each button's tooltip says what it does — `BarAction` takes
an optional `tooltip`, shown through `CellTooltip`. The bar
is `SelectionBarFrame`, which the Files page uses too.

**Table** — the hard part, see below. Rows are two lines, name over model, with a dot for the device's
state; an unauthorized device says to accept the prompt instead of its model. **Compact device rows**
in Settings puts them back to one 28dp line, which is what the 45-device rig wants. Selection is the
row's own tint — no tick boxes.

**Right-click menu** (`DeviceMenu`, shared by List and Icons) — Edit ›, the two Copy items, then
what opens a view (Mirror, View Logs, Browse, Device Details, Screenshot), then what acts on the device
(Commands ›, Install, Restart — which asks first), then Disconnect for a wireless one. Mirror is a submenu (scrcpy /
Built-in) only where scrcpy can reach a device. Commands › lists the saved commands, then
`commands.txt`'s under their own headings, then Run command…; the file is read as the submenu opens.

A right-click inside a multi-selection acts on **the whole selection** — every item, not just the
copies. A heading says how many devices; Edit, Browse and Device Details are left out, since they
open one device; actions that talk to a device skip any offline ones in the selection. Restart,
Disconnect, Reconnect and a command run on up to 8 at once and toast one count of the failures
rather than a toast per device. Copy field / Copy line put one line per selected device on the
clipboard, in the order shown. ⌘C (Ctrl+C) is Copy line for the whole selection, unless the search
box has focus. An offline row's menu is the two Copy items, then Reconnect (wireless only) and
Remove; everything else needs a device to talk to.

**Dropping files** from Finder or Explorer installs an APK and copies anything else (`InstallManager`).
With several devices selected the drop goes to all of them, wherever it lands; with one or none it
goes to the row under the pointer, or to the selected device when it's over no row. Whichever devices
it would reach are ringed while the drag is over the table. The row comes from `DataTable`'s
`dropAt`/`onDropRow`, fed by `fileDropTarget`'s `onMove` — on desktop the AWT drop point times the
window's density, the same sum Compose's internal `positionInRoot` does. A drop holding an APK asks
first — naming the device when it's one, counting them when it's several — and the devices are the
ones it would have reached when it was let go, not wherever the pointer is when Install is clicked.
A drop with no APK copies straight away.

**Details panel** — opens beside the table from the Details toggle next to List / Icons, which stays
lit while it's open. It has no action tiles of its own; the selection bar covers them. At its top, a still of
the device's screen: a one-shot `screencap` every 10s while the panel shows it, not the mirror's
stream, and a click opens the mirror. Each tick is one exec, `CMD_PREVIEW_STILL` in
`DeviceTransport.kt`, which greps `dumpsys power` on the device first and answers `SCREEN_OFF`
instead of a PNG while the display is asleep or dozing; the panel draws that as a black screen with
"Screen off". The grep is a plain one, not `grep -q`: an early exit makes `dumpsys` print a
broken-pipe error into the same stream, ahead of the marker. A remote server has no such check and
always sends the PNG. The frame is a fixed `Dimens.previewHeight` tall from the start, so nothing
below it moves when the still arrives; its shape comes from `DeviceDetails.CMD_SCREEN_SIZE`, asked
alongside the first still. That reads the input viewport's `logicalFrame`, which follows rotation,
because `wm size` gives the natural shape (a landscape tablet says 1200x1920). It falls back to
`wm size`, then to 9:20. The last still per device, shrunk to the preview's
height, is kept in memory, so returning to a device shows it at once with a spinner over it while the
next one loads. A refresh button in the frame's top-right corner asks for a still now, and that
corner shows the spinner while one loads.

**No devices** — three cards in place of the table: the USB steps, Wi-Fi pairing, and another
computer, the last two opening the Connect window, which already does both. Under them, which adb
server the app is reading and a link to change it.

**Status bar** — the version and the app's heap on the left, what the app is doing — or "History" —
in the centre, and on the right how long since the newest device read, then the device count ("2 of
12 selected" while a selection is live, "5 of 12 shown" while a chip or search hides some). It ticks
every 5s.

The version and the status are `StatusBarButton`s — the Swing `HoverLabel`: flat until hovered, then
a grey chip. The version opens the app's own log through `editLocalFile` (`Desktop.edit`, so the OS's
editor rather than Finder). The status fills green — red on an error — behind a running command, as
the Swing label does, and opens **History**: `StatusManager.history`, newest first, the last 100, in a
`DataTable` with a filter field. Rows multi-select and copy from the right-click menu; a double-click
opens the line's `detail` — what a summary stands for, such as an install's one line per device —
which the bar itself never shows. **Only how something ended goes in** — a running line
("Installing…", "Connecting to…") shows on the bar and is gone. The device tracker posts a line
whenever a device connects, disconnects or drops offline, so History answers "when did that cable
go?". A connection's first list is one "N devices found" line instead, or 45 devices at startup would
fill half of History.

### The table is the piece with no shortcut

Compose has no data table, and neither does any library worth adding. **FileExplorerKMP builds its
file list by hand on `LazyColumn` + `LazyListState`**, and that is what `ui/components/DataTable.kt`
is ported from — it is the same problem, and every awkward detail there was already paid for once.

The details that matter, each of which is a bug if you get it wrong:

| Detail | Why |
|---|---|
| **`onKeyEvent` before `focusable()`** | key events dispatch to the focused node and bubble **up** through its parents. A handler placed after `focusable()` sits *below* the focus target and never sees a single press |
| **Hand-rolled press handling, not `combinedClickable`** | `combinedClickable` defers the single click by the double-tap timeout. That delay is exactly what makes a list feel laggy to select in |
| **One drag gesture for the whole header, on a node that never moves** | see below |
| **A press on an already-selected row doesn't collapse until release** | otherwise dragging a group of five rows would carry only the one under the cursor. Every native file manager does this |
| **A row is exactly as wide as the header, resize gaps included** | the header and the rows are two scrollers sharing one `ScrollState`, and each clamps it to its **own** extent. Rows short of the header by the gaps stopped first, and scrolled hard right the header slid on past the cells under it. The `LazyColumn` is sized to the columns too, so it scrolls as far with no rows |
| **Stripes painted by the container, not per row** | `Modifier.drawBehind` anchored to `firstVisibleItemIndex`, so they carry on past the last row to the bottom of the viewport and don't walk as the list scrolls |
| **`isRealPress`** | Compose invents a `Press` for a pointer that entered the window already held down (`SyntheticEventSender.sendMissingPresses`). Dragging a mirror window over the table would otherwise select whatever it passed over. Only the platform can tell the two apart, so it's an `expect val` |
| **Selection as an immutable `Set` + anchor + lead** | `key in selection` is O(1), asked once per visible row per frame. The *anchor* is where a shift-range starts; the *lead* is the keyboard cursor |
| **Reveal-on-move scrolls only when the row is off-screen** | scrolling a row that is already visible makes arrow keys feel like they jump. And it is a `requestScrollToItem`, not a `scrollToItem`: the suspending one sets `isScrollInProgress`, which reads as a **gesture** to anything watching for one — the log viewer decides Auto Scroll that way, and moving the selection with the keyboard is not a gesture |

What the table does today:

- **Keyboard:** ↑/↓, Shift+↑/↓ to extend, **⌘↑/⌘↓** to the ends, **⌥↑/⌥↓** by a page, Home/End,
  PageUp/PageDown, ⌘/Ctrl+A, Escape, Enter to activate, and type-to-select with a 900 ms buffer
  (typing `gal` jumps to the Galaxy). The modified arrows are matched **before** the plain ones in
  `handleKey`, or ⌘↓ moves the selection one row and the jump never happens. All of it is the table's
  own, in one place: the log viewer had its own ⌘↑/⌘↓ that scrolled the *view* instead, so the same
  keys did two different things in two windows.
- **Mouse:** click replaces, ⌘/Ctrl-click toggles, Shift-click extends from the anchor, double-click
  activates, right-click opens a menu at the pointer and keeps an existing multi-selection.
- **Columns:** click to sort with a ▲/▼ indicator, drag the trailing edge to resize (with an E-resize
  cursor on desktop), drag a header to reorder, right-click a header to hide/show/reset. Order,
  widths, hidden set and sort all persist through `SettingsManager` — the **width** write through a
  `Debouncer`, because `draggable` reports every delta of a resize and a settings write rewrites the
  whole properties file on the calling thread. The in-memory width still changes per pixel; only the
  file waits for the drag to stop.
- **Fit to width** (`fitColumns = true`, the device table): the widths are proportions, scaled so
  the row ends exactly at the table's edge and never scrolls sideways — Swing's
  `AUTO_RESIZE_SUBSEQUENT_COLUMNS`. Dragging an edge takes from or gives to the columns after it,
  and every shown width is written back, so after a drag the stored widths are the shown ones until
  the window next changes size. The last column's edge doesn't drag: nothing follows it to pay.
- **Column identity:** the device table's columns are `TableColumn` — a `DeviceColumn` enum constant
  or a `CustomColumn` — and `DeviceTableState` keeps order, hidden set, widths and sort by
  `TableColumn.id`. A built-in's id is its enum name, which is what those prefs held before custom
  columns, so older layouts still load. Its `all` and `visible` lists are set in the same call as
  the change behind them, not derived on another dispatcher: a header drag swaps once per pointer
  event and maps each swap's indices through `visible`, so a list a step behind sent the next swap
  to the wrong column. See **Custom columns** below.
- **Model column** is left out of the device table while rows are two lines, since the model is
  already under the name; Compact rows bring it back (unless hidden). Header reorder indices are
  mapped back onto `DeviceTableState.visible` for that reason.
- **Tooltips:** rest the pointer on a cell and it answers with the value in full — but only when the
  value didn't fit, which is what makes them worth leaving on. Always on in Devices and Files;
  Logs has its own pinned panel and switch.
- **Chrome:** alternating stripes, a selection that greys out when the window loses focus, and a real
  desktop `VerticalScrollbar`/`HorizontalScrollbar` behind an `expect` (a no-op on mobile, where the
  platform draws its own).

**Columns reorder by dragging a header, and the whole column comes with it.** Header *and* cells
travel with the pointer and draw over their neighbours, which is what a JTable does
(`BasicTableUI.paintDraggedArea`) and what makes it obvious which column is moving — see
**Dragging a column** below.

### Context menus

`ui/components/AppPopupMenu.kt`, ported from FileExplorerKMP's `AppMenu`. **Not Material3's
`DropdownMenu`**, for two reasons that can't be worked around from outside it: it forces a 48dp
minimum item height through an internal `sizeIn` applied *after* the caller's modifier — so it can't
be shrunk to the ~24dp a desktop menu uses — and it highlights with a ripple rather than the inset
rounded pill the platform draws.

**A menu has to be composed inside the thing that was clicked.** `Popup` positions against its
anchor, which is whatever layout node it sits in — so a menu placed in the table's container and
offset by a position measured within a *row* opens at the top of the table, which is exactly the bug
this replaced. `DataTable` therefore takes the menu as a **slot** (`rowMenu`, `headerMenu`) and
composes it inside the row or header cell that raised it.

Two other details worth keeping:

- **Off-screen handling.** Past the right edge the menu is pulled back flush; past the bottom it
  flips to sit *above* the pointer, rather than letting its last item fall off.
- **Submenus.** `AppMenuScope.Submenu` opens a nested, **non-focusable** `Popup` beside its row,
  on hover or click — the parent stays the focused layer, so a click outside both dismisses the lot
  while a click inside the submenu reaches its item. Hovering any other item of the parent closes it.
  It opens to the right, or folds back over the parent where there's no room.
- **Focus comes back.** A context menu is a focusable `Popup`, so opening one takes the keyboard away
  from the table and closing it does not hand it back — the arrow keys would silently stop working
  until the next click. Every menu re-requests the table's focus on dismiss, through a
  `LocalTableFocus`.

**Rubber-band selection** works over empty space. A press on a row consumes its own gesture, so only
a drag that started on blank space bands — and it uses `awaitRealPress`, or dragging another window
across this one would select every row it passed.

### Custom columns

The Swing app's `LABEL:TYPE:VALUE` custom columns, less QUERY, as a form rather than a text box. A
column is a `CustomColumn` (`data/TableColumn.kt`): an **App version** (a package's `versionName`) or
a **System property** (a `getprop` key), with a header.

- **Where:** right-click any header › **Add Column…** (it goes in just after that header), or
  Settings › Table › **Add a custom column** (it goes on the end). A custom column's header menu also
  has **Edit …** and **Remove …**.
- **The dialog** (`CustomColumnDialog`): a two-way toggle for the type, the package or property
  field, a fixed-height panel, then the header. While something is being typed the panel lists the
  matching packages or property keys on the first preview device (`pm list packages`, or the
  `getprop` already read); otherwise it's the **preview** — what the column would say on up to five
  devices (the selection's ready ones, else the first ready ones), read 400 ms after typing stops,
  with *not installed* / *not set* / *no answer* told apart. The header follows the field (the last
  part of the name that says something: `org.telegram.messenger.web` → Messenger) until someone types
  their own. The panel is fixed-height because a desktop dialog window packs to its content once.
- **Reading the values** (`DeviceManager`): the fixed details batch carries one
  `dumpsys package <pkg> | grep -m1 versionName=` per App version column, so a version costs no round
  trip of its own and is re-read on every full refresh. A property comes from that batch's
  `getprop`, whose whole map `DeviceManager` keeps per device (off `Device`, so row updates don't
  compare 800 entries) — a new property column fills from it without asking any device. A column
  added or changed is read at once by `watchCustomColumns`; values land in `Device.customValues`,
  keyed by type and key, so renaming a column reads nothing again. Connections that send their own
  details (`hasDeviceDetails`) don't run the batch, so their devices show these columns empty.
- **Sorting** goes through `NaturalKey`, so `11.10.0` sorts above `11.9.2`.

### A menu can be about the column it was opened on

`rowMenu` is handed the column the right-click landed on, worked out from the press x and the widths
by the same `columnAt` the header uses — they have to agree, or a menu would name a different column
than the one under the pointer. That is what "Copy Field" means by *field* (the Swing menu copies the
cell you clicked, not the row's name), and it is why the log viewer's Show only / Hide are about the
tag or app that was clicked, and only appear on those columns.

### Dragging a column

**A JTable moves the whole column**, not its header: the header and every one of its cells travel
with the pointer and draw over their neighbours, while the columns being passed shift underneath.
`DataTable` does the same, through a `ColumnDrag` holder the header writes and every row reads.

Three details make that cheap enough to do sixty times a second on a 45-row table:

| Detail | Why |
|---|---|
| **The dragged column is tracked by *identity*, not index** | the order changes mid-drag, and an index would point at whichever column had just moved into the slot |
| **The travel is only ever read inside a placement lambda** (`Modifier.offset { … }`) | it changes every frame. Read while composing, one drag would recompose every visible cell as fast as the mouse reports — in a placement lambda only the dragged cells are re-*placed*, and the ones standing still don't even read it, because `column == drag.column` short-circuits first |
| **`zIndex` and the background are read while composing** | they change twice a drag — when it starts and when it ends — so the cost lands where it belongs |

A dragged cell paints its own row's colour under itself (`bandColor`, or the selection) and rules its
two edges, because it is passing *over* cells that would otherwise show through it. The stripes are
painted by the container, so a moving cell has to repaint the band it is in. The header goes darker
(`headerDragged`) rather than picking up a drop shadow — a JTable's is pressed, and a shadow here
falls on the first row.

**The swap happens when the dragged column's centre passes the neighbour's centre**, not when it
enters the neighbour's slot. That distinction is the whole trick: entering-the-slot oscillates,
because after the swap the pointer is immediately back inside the slot it came from. Comparing
centres leaves a gap of the dragged column's own width behind it, which is hysteresis for free. The
comparison is looped, so one fast flick walks a column several places instead of lagging a step
behind the cursor.

The first version of this was broken two ways, and both are worth writing down because they are easy
to walk back into:

1. **A per-cell `pointerInput` keyed on `columns`.** A reorder changes that list, which restarts the
   modifier and cancels the gesture — so the drag died after exactly one swap.
2. **Measuring the drag against a node that `Modifier.offset` was moving.** `positionChange()` is in
   the node's own coordinates, so moving the header under the pointer counted as pointer movement:
   a feedback loop, and the column ran away from the cursor.

Both go away with **one gesture on the header row**, which never moves, keyed on `Unit` and reading
the column list through `rememberUpdatedState`. The gesture also keeps its **own copy of the order**:
`onReorder` writes a `StateFlow` and the composable reading it has not recomposed yet, so doing the
next frame's arithmetic against `columns` would use the pre-swap list and make the header fight the
cursor. Sort, reorder and the context menu are all that one gesture, because `clickable` +
`detectDragGestures` fight over the same press — the click fires on release whether or not the column
moved, so every reorder also re-sorted the table.

### Tooltips

A cell answers when the pointer rests on it for 600ms — Swing's `ToolTipManager` waits 750, and a
table is scanned rather than read, so the pause *is* the feature: without it every cell between here
and where you were going pops a bubble.

`DataTable` takes one `tooltip(row, column, clipped)` lambda and wires it to every cell. **Null turns
the whole thing off and costs nothing per cell** — no wrapper, no gesture node — which is what the
log viewer passes. Devices and Files always pass one; there is no setting for it.

The `clipped` argument is the interesting half, and it is the Swing table's `getTextIfTruncated`
question: *only tell me the values that didn't fit*. `TableText` already knows — `onTextLayout`
reports `hasVisualOverflow` — so it writes the fact into a `LocalCellClipped` that `CellTooltip`
reads once the pause elapses. Nothing observes that state while composing, so the write during
layout recomposes nothing. A column whose cell **can't** show its value at any width ignores
`clipped` and answers regardless: Battery is a bar with no number on it, and Booted shows when a
device came up rather than how long it has been up. Name answers too on a server's device, with the
server it is on — the server icon in front of the name stands for it.

The header follows the cells: in a table with tooltips, a column title cut short by a narrow column answers with its whole
name, and one that fits says nothing. Its `CellTooltip` consumes no pointer events, so the bar's
click-to-sort and drag-to-reorder still get every press — and a press puts the bubble away.

The bubble is placed where the pointer was when the pause elapsed and then stays put — a tooltip that
follows the cursor is a tooltip you can't read — and its `Popup` is **not** focusable, or it would
take the keyboard and stop the table's arrow keys dead. The log viewer keeps its own pinned panel
instead (`MessagePanel`): its messages are too long for a bubble, and one covering the rows you are
comparing against is worse than none.

### Colours

The palette is FileExplorerKMP's (`ui/theme/Theme.kt`); the **table** looks like EngageAdminKMP's, so
the two apps' tables read the same: a 38dp header on a pale `#F7F8FA` band with 12sp semibold titles
in `#4A505C`, a chevron for the sort, short separators in the header only, and full-width stripes of
`#FAFBFC` with a hairline `#EEF0F3` under each row. EngageAdminKMP gets that look from
`ua.wwind.table-kmp`; this app copies it into `DataTable` rather than taking the library — it pulls in
`material-icons-extended` (about 37MB, which EngageAdminKMP trims by hand), its cache here holds no iOS
artifact, and it would trade away `DataTable`'s keyboard, type-ahead, column drag, tooltips and the
log's scroll anchoring. The device-state colours are the Swing app's (`#188600` online, `#808080`
offline, `#FB6D08` busy, `#FBF708` not-ready). Busy covers a device in use as well as one running a
command: mirrored, or with its log streaming.

That last one is unreadable as a thin bar on white, so the battery gauge's amber band uses `busy`
rather than `unauthorized`.

Cells are **13sp** and header titles 12sp, EngageAdminKMP's sizes; a compact device row is 32dp and
a comfortable one 44dp (name over model). It used to copy the Swing table's 16sp Arial. `Fonts.table`
still names the face as the platform's sans rather than leaving it to Material, which is free to be
the system *UI* font (SF on macOS, wider at the same size). The log table sizes itself (⌘+ / ⌘-).

The size is set through `tableTextStyle`, not by overriding `fontSize` on a Material style, because
that keeps the style's **line height** — `bodySmall` is 16sp — and a glyph in a line box exactly its
own size loses its descenders. Unspecified hands the line height back to the font.

Two more things about the colours are worth keeping rather than re-deriving:

- **`rowStripe` is a few percent off `listBg` — darker on a light ground and *lighter* on a dark
  one.** It can't be produced by inverting; the gap that reads right on white is invisible on black.
- **The scrollbar thumbs flip ground**, black at low alpha on light and white at low alpha on dark,
  and at a *lower* alpha there — a light thumb reads heavier than a dark one at the same opacity.

Stripes are **full-width bands** with a hairline under each real row; past the last row the stripes
carry on to the bottom of the viewport but the rules don't, so the empty space doesn't read as rows
waiting to be filled.

**No table has the tiled background any more.** The Swing app's `background.png` used to be tiled
behind the rows (`Modifier.watermark()`); the redesign's tables are plain white, and the phone is
the only place the watermark is still drawn, behind its whole screen.

The device-state colours (online / offline / unauthorized / error) stay fixed values: they mean
something regardless of appearance, and both read on either ground. Everything else comes from
`LocalPalette`, which follows the Theme setting — light unless it's changed.

**A selected row is a green tint under the row's own text**, not the blue band with white text the
Swing table draws — the redesign's selection, and it keeps a log line's level colour readable while
it is selected.

### Every window keeps its title bar

The device list's window had its toolbar in the title bar for a while (macOS `fullWindowContent`),
which looked closer to Finder — but the window then had nothing to drag by except the toolbar's own
gaps, and a title says which device a window is for. So every window has an ordinary title bar.

**Mirror windows keep their title bar.** They have nothing at the top but the device's screen, the
traffic lights would sit on top of it, and the title is the device's name — which is worth reading.
What they do have at the *foot* is the same bar the phone's mirror has: Back, Home and a keyboard key
as icons, More holding Recents, Power and the three quality levels, and the measured frame rate at
the right. It is one composable for both, described in [MOBILE-UI.md](MOBILE-UI.md) — including what
the keyboard key does on a desktop, which is to point the physical one at the device, and how the
wheel zooms and pans a frame that has no pinch to give it.
Windows and Linux keep an ordinary title bar everywhere for now; going without one there means
drawing your own close/minimise/maximise buttons.

### Device details

Everything in the table past the model comes from `data/DeviceDetails.kt`, ported from the Swing
app's `fetchDeviceDetails`: nickname, phone, IMEI, free space, battery level and charging source.
The parsers are pure functions; `DeviceManager` runs the commands through the connection each row
came in on, so both the adb and HTTP routes get them — and a table holding two desks' devices asks
each device's own desk.

| Value | Command |
|---|---|
| nickname | `settings get global device_name` |
| phone | `service call iphonesubinfo 15 …`, falling back to `12` |
| IMEI | `service call iphonesubinfo 1 …` |
| free space | `df /data` |
| battery + power source | `dumpsys battery` |
| custom labels | `cat /sdcard/android_device_manager.properties` |
| boot time | `cat /proc/uptime` |

**Everything is batched into one round trip per phase, and devices run in parallel.** Every `exec:`
opens a socket to the adb server, so six commands across 45 devices was 270 of them, run one after
another — the table took many seconds to fill in and said nothing about why. Batched with an `echo`
marker between the commands, and with 12 devices in flight at once, a fleet is two round trips deep.
`readDetails` logs its device count and elapsed time, and each device logs its own.

**A device list push fetches only what arrived.** The first list a tracker delivers — at launch,
after Refresh, on the way back from the background — is read in full; after that, only devices that
are new, came back online, or still have no properties. Re-reading the whole fleet on every push
meant one device flapping on a 13-device hub ran 13 fetches a second, each cancelling the last, so
the timed battery refresh never finished. Every connect, disconnect and offline is logged at info
with the device's serial (`announceChanges:`), which is how a flapping device is found.

**A device that drops out of the list stays, as offline.** `DeviceManager.setDevices` keeps it in
its place with `Device.goneSinceMs` set, its details intact, until it has been gone for
`KEEP_OFFLINE_HOURS` (default 24, 0 = drop at once); `pruneGone` on the refresh timer clears the
expired ones, since a quiet fleet sends no push to do it. A row that comes back keeps its battery
and properties and is re-read as an arrival. Only an *online* device dropping out says
"disconnected" in the status bar — one already offline looks the same kept as it did listed, and a
device stuck flapping between `offline` and gone (seen on a Samsung that never finished the adb
handshake) would otherwise post every second.

**A device that isn't connected keeps its name, and says when it last was.** adb's line for an
`unauthorized` or `offline` device is the serial, the usb port and a transport id — no model — so
`DeviceManager.merge` keeps the model, product and device name from the row before it rather than
taking the list's blanks. The moment a row goes from connected to anything else is `Device.lastConnectedMs`,
and the Name cell's tooltip says "Last connected MM/dd h:mm a" on any row that isn't connected — a
tooltip rather than a column, since that column would be empty on nearly every row. The same merge
keeps `lastUpdateMs` across pushes (cleared for a device coming back), so the Stale filter isn't
reset every time anything on the hub is plugged in.

**…and that outlives a restart.** `DeviceCache` saves every device's last details to
`devices/devices.json` (keyed by `Device.id`), from `DeviceManager.devices`, at most one write per 10
seconds — in practice one per refresh, since the battery changes. A device the first list shows as
already not connected is filled in from it (`SavedDevice.fill`), its "last connected" being the last
time it was heard from. A connected device is never filled in: its own details arrive in a second.
Not a server's devices, which that server keeps, nor Demo Mode's; entries unseen for 30 days are
dropped on load.

**Remove** (an offline row's menu) takes every offline device in the selection. A device adb still
lists stays hidden while it only ever says `offline` — `DeviceManager.dismissed` — so Remove sticks
on a flapping device; any other state brings it back, since then there is something to act on.

Three more things worth keeping from the original:

- **`service call` returns a Parcel dump, not a string.** The value is UTF-16 in the quoted column,
  so every other character is a NUL printing as `.`; taking the digits out of each quoted run and
  joining them is what reassembles it. A tablet or a TV has no `iphonesubinfo` service at all, which
  is not a failure.
- **The fetch is split in two.** The fixed half (properties, nickname, phone, IMEI) runs once per
  device and never again while it stays plugged in; only battery and free space are re-read on the
  `DETAILS_REFRESH_SECS` timer. Re-reading a phone number every minute across 45 devices is 45
  pointless round trips.
- **A failed read keeps the last good value** rather than blanking the cell — the number was true
  when it was read, and an empty cell reads as "unknown" instead of "stale".

The labels a person types — device name, phone, Custom 1/2 — are written **to the device**, not to
this app's settings: `settings put global device_name` for the name, and the same
`/sdcard/android_device_manager.properties` file the Swing app uses for the rest. A label belongs to
the phone, not to whichever desk it is plugged into, and the two apps read each other's.

`PowerStatus` now names the *source* (`AC`/`USB`/`WIRELESS`/`DOCK`/`NONE`) rather than
charging/discharging, which is what the Swing app tracks: a phone on a dock and a phone on USB behave
differently on a bench.

### Dialogs

**There are two families, and new work belongs in the second one.**

`BaseDialog` (`ui/dialog/`) is the one ported from DashboardWeatherKMP. Around it sit the generic
dialogs in `ui/dialog/common/` — `ConfirmationDialog`, `TextInputDialog`, `OptionsDialog` (radio
buttons), `MultiSelectOptionsDialog` (checkboxes), `SliderDialog`, `StepperDialog` — and the rows in
`ui/setting/` that open them: `SettingItem` and its slider, stepper and switch variants, under a
`SectionHeader` or a `CollapsibleSection` when a form has enough of them to want folding. **A new dialog goes here.** `ConfirmDialog` / `InputDialog` are
thin request-shaped wrappers over the first two, so every existing `ConfirmRequest` and
`InputRequest` call site draws the new one without knowing.

`AppDialog` (`ui/components/`) is the older desktop-only panel and is what Command, Logs and Send
Input still use. It is a plain panel with the buttons bottom-right where a desktop puts them, inside
a real OS window.

**Nothing in either family uses Material3's `AlertDialog`.** It draws a 28dp-radius floating card
with 24dp padding and pill buttons — a phone dialog on a desktop — and it doesn't answer Enter or
Escape. `AppTextField` replaces `OutlinedTextField` for the same reason (floating label, 56dp
minimum height, Material's focus animation), and `AppCheckbox` replaces `Checkbox`, which is 48dp of
touch target.

**The same `BaseDialog` is two different things on the two platforms.** Everything about that comes
from one `expect val` — `dialogsAreWindows` in `DialogContainer.kt` — and it is the difference that
matters most, because a dialog is now the app's main way of showing a form:

| | desktop | phone |
|---|---|---|
| what it is | a real OS window | an overlay over the app |
| heading | the window's own title bar | a coloured title band with a close X |
| subtitle | — (one line is all a title bar has) | a dimmer second line inside the same band |
| shape | flat, square, a fixed `dialogWindowWidth` | rounded card, fills the width |
| buttons | bottom-right, natural width | split half and half |
| moving it | drag it anywhere, off the app if you like | nowhere to move to |
| a second dialog | its own window; the first stays up | replaces the first, which comes back after |
| Escape / Enter | the window handles them | the card handles them |

Three things make that work:

- **`isTopDialog()`** (`ui/dialog/DialogStack.kt`) — only consulted where dialogs are *not* windows.
  On a phone a dialog opened from another is a step deeper into one flow, not a second thing on
  screen, so only the innermost draws; the levels behind stay composed and keep their scroll
  position. On the desktop every level gets a window and they all stay up, which is what a window
  manager is for. Both paths call it, because the registration is what keeps the stack honest.
- **The card takes focus, but yields it.** On the overlay path `BaseDialog` requests focus on its own
  card so Enter and Escape work in a dialog with nothing focusable in it. That request is declared
  *before* the content, so a field inside that asks for focus runs later and wins — get the order
  wrong and the soft keyboard never comes up on a phone. The window path doesn't need it: the
  desktop container answers both keys itself.
- **The overlay measures inside `safeDrawingPadding()`.** That is the union of the system bars, the
  cutout *and* the keyboard, so it is both what keeps a tall dialog's title out from under the clock
  and what keeps a `TextInputDialog`'s field above the soft keyboard — the dialog's measured height
  shrinks when the keyboard opens rather than the field sliding under it.

**Settings is tabs on the desktop and a drill-down on a phone.** The desktop's `SettingsDialog` is
the Swing app's tabbed window — General, Devices, Logs, Files, scrcpy, Connection, About — each tab a
form of rows under section headers; on a phone the same tabs are a list, each opening a dialog of its
own. Both draw the same per-tab bodies, so the two can't drift. A single long scroll broke on the
phone, where it is a page and a half with no room for the headers that made it readable. There is no
`SettingsScreen` and no `WindowKind.SETTINGS`: on the desktop the dialog *is* the window. See
[SETTINGS.md](SETTINGS.md).

**Settings rows are sized twice.** `SettingItem`, `SettingSwitchItem`, `SettingSliderItem` and
`SettingStepperItem` read `LocalCompactUi` (provided by `App(compact)`) through `Dimens`. The
weather app's row is a 26dp icon and a 20sp label read at arm's length; the same row in a 560dp
desktop form window is cartoonish, and the desktop is the workload that matters. The value on the
right is red on purpose and is the one place in the app that uses red for something that isn't
wrong — in a list of thirty rows it is the only part anyone scans.

**`DialogContainer` is the `expect` under both families.** The desktop actual is a `DialogWindow`
sized to its content (`DpSize.Unspecified`), which is what the Swing app's `JDialog`s were, with the
form's colour under the whole window so one made bigger than its form stays a single panel; a phone
gets an overlay, because a phone has no windows. `AppDialog` draws its own heading only when the
container has none (`LocalDialogTitled`). Escape and Enter are handled by the *window* as well as by
the panel, so the default button answers Enter in a dialog with no fields in it — anything focused
inside sees the key first and can consume it. A `DataTable` takes focus as it appears, so it claims
Esc only when it has a selection to clear; with none, Esc reaches the window and closes the dialog.
(Handling Esc in the window's *preview* instead would close the dialog over an open `Popup`, which is
a layer of the same window — the filter editor's App list.)

The window measures its form **once**, when it opens. A form that grows afterwards calls
`LocalDialogFit`, which sets the window's height to the form's preferred height directly; on a phone
it does nothing. Not by handing the dialog state `Dp.Unspecified` again — that packs the window to
the screen's height before shrinking it, and the window flashes tall on every re-fit. A growing part
of a form needs a `heightIn(max)` cap and its own scroll rather than a `weight` — the window measures with
an unbounded height, and a weighted child measured that way comes out zero tall.

This has one consequence worth knowing: a `Popup` is drawn inside its own window's layer, so a menu
opened in a dialog is clipped to that dialog, which is only as tall as its form. `AppPopupMenu`
therefore caps itself to `LocalWindowInfo.containerSize` and scrolls — an eight-item picker in a
190dp dialog shows seven of them and takes the wheel.

**The filter editor is structured**, not a text box: a name, then one row per rule of
where / and / or · [column ▾] [condition ▾] [value] ×, and a dashed + Add rule. It offers the
design's columns (App, Tag, Message, Level, and Any, which a saved text search uses) and eight
conditions (is, is not, contains, does not contain, starts with, does not start with, ends with, does
not end with); a filter carried over from the Swing app that uses Date or Thread keeps that column on
its own row. The last rule can't be removed. The rules and the summary under them scroll once they pass
`Dimens.filterRulesMaxHeight`; until then the window refits (`LocalDialogFit`) whenever a rule is added or removed or the summary's text or count changes — a value typed long enough wraps the summary onto another line, and a window that didn't grow for it took that line from the buttons. Over the rows, **All / Any** (`SegmentedToggle`): rows are
`LogTermSpec`s joined with `&&` for All or `||` for Any into the same expression string the
saved-filter file already speaks, so nothing downstream knows the dialog exists. Under them, a
summary box: the filter in words, how many lines it passes on its own of all held on the device, and
"Combined with *A* + *B*" when the tab has other filters on — re-counted 150ms after the last
keystroke (`LogsSource.count`). A new filter's button is **Save and turn on**; an edited one keeps
whether it was on. Deleting is the 🗑 in the + Add filter panel, behind a prompt, not a button
here. An **App** rule has a ▾ beside its value listing the apps the log has lines from
(`LogsSource.pids`, named through the process table, read once as the editor opens), with a search
box over it; Enter takes the first match, and typing a name into the rule still works. The list is
its own focusable `Popup`, which is a layer of the dialog's window rather than a child of the form,
so it consumes Escape itself — left alone, the key reaches the window and closes the whole dialog. `LogTermSpec.parse` reads a filter back,
which is what makes Edit work on one typed by hand or written by the Swing app. Quotes go outside both the `!` and the stars
(`msg:"!*hello you*"`), because that is the order `LogTerm.parse` strips them in.

### Making it fast enough for logs

The log viewer is the reason this component is generic. `LazyColumn` only composes visible rows, so
row count itself is cheap — what isn't:

- **`rows.map(rowKey)` runs on every change to the row list.** Fine for 45 devices; at 100,000 log
  lines appending continuously it is O(n) per append. When the log viewer lands, either key on index
  or keep the key list incrementally.
- **`rangeTo` uses `indexOf`**, which is O(n) per shift-click. Cheap now; an index map is the fix.
- **Nothing per-row may collect a flow.** One `SettingsManager` read per row would mean 40 collectors
  on screen. Read once above the list and pass the value down — the same rule FileExplorerKMP follows
  for its icon setting.
- **Selection changes must not recompose every row.** They don't: `selected` is a `Boolean` derived
  from an immutable `Set`, so only the rows whose value actually changed recompose.

### The menu-bar / tray icon

A second, smaller device list: the icon shows the device count, and the menu lists every device with
four inline actions — Mirror, Browse, Logs, Screenshot — plus Open and Quit.

The Swing app gets this from **dorkbox SystemTray**, and had to force a Swing-drawn tray on macOS to
get icons at all, then hand-draw each row (`TrayUiFactory`) because a native menu can't hold buttons.
Compose Desktop's own `Tray` has the same wall: it builds an AWT `PopupMenu`, which on macOS is a
native menu — text items and separators, no icons, no per-row buttons.

**So `AppTray` doesn't use `Tray`.** It adds a plain AWT `TrayIcon` with no menu, and a click on it
opens `TrayPopup`: an undecorated, transparent, always-on-top `DialogWindow` drawn in Compose with
the context menu's look (`AppMenuScope` for Open, the server headings and Quit). That is the same
trick dorkbox's Swing tray plays, so nothing native is given up that the Swing app had.

- **Placement** — left edge at the click, under the menu bar when the click was in the top half of
  its screen, above the taskbar otherwise, clamped onto that screen's usable bounds. Placed again on
  every resize, because the height is `Unspecified` until the content is measured.
- **Dismissal** — on focus loss, the way a menu closes on a click elsewhere, and on Esc. A click on
  the icon while it's open closes it; a click within 400ms of a focus-loss close is that same click
  and doesn't reopen it.
- **Dialog, not window** — an ownerless dialog gets no taskbar button on Windows.
- **Rows** — this computer's devices, then each connected server's under a "Server: name" heading
  (inline, where Swing used a submenu), each sorted by name and scrolling past the screen's height.
  A row is the device's mark (the device list's `DeviceStateMark` — dot or server icon, orange while
  in use), name and Mirror / Browse / Logs / Screenshot; a click elsewhere on it
  shows the Devices page. A device that isn't ready is drawn disabled. Browse, Logs and Open bring
  the device list forward through `WindowManager.bringToFront`, which the window answers on its
  `raise` flow — the tray belongs to no window and can't raise one itself.

**The icon** is `trayIconImage`, a port of the Swing app's `getTrayIconWithCount`: the count on an
android head (eyes instead at zero), drawn at 64px with auto-size on. The digits are **cut out** of
the head rather than painted in a second colour, so on macOS it works as a template image
(`apple.awt.enableTemplateImages`, set in `main`) and the menu bar colours it. Elsewhere the head is
white or black after skiko's `currentSystemTheme`, re-read every 5s since nothing reports a change.

The icon only appears while **Stay in the menu bar when closed** is on — a tray icon that can't be
dismissed is one someone has to look at forever. With it on, closing the last window leaves the app
running and the icon is how it comes back — and on macOS the Dock icon goes while no window is
open, so the app isn't in the Dock or ⌘-Tab twice over. That is `MacDock.setVisible`, the Swing
app's `setDockIconVisible` ported: `NSApplication.setActivationPolicy:` through JNA, since AWT only
reads `apple.awt.UIElement` once at launch. The first window back restores the Dock icon and
activates the app so the window lands in front.

---

## Screens beyond the device list

`WindowManager` grew three more window kinds, all opened through `openOnce` so a second one on the
same device raises the first instead — two logcats on one device double its load for nothing, and two
mirrors halve each other's frame rate.

**Every kind of window remembers its own size**, keyed on a `WindowKind` — the content without the
device it is for, because a person sizes a log window once rather than once per serial, and a pref
holding a rect per device grows for as long as the app is used. Before this a new window inherited the
bounds of whatever opened it, so View Logs came up at the device list's size; now the size is always
its kind's (last-left-at, or the kind's default from `Dimens`) and only the *position* cascades — off
the last window of the same kind if there is one, so a second one doesn't land exactly on the first,
and otherwise off whatever opened it.

The **position is not persisted past the run**. A saved position is only meaningful on the screens
that were attached when it was saved, and one restored onto a monitor since unplugged is a window
nobody can reach. Sizes go to `AppPref.WINDOW_SIZES` as `{"LOGS":"1200x700"}` — readable in a
properties file someone opens — written through a `Debouncer`, since a resize reports every frame of
the drag. The size is recorded even while the window's position is still `Aligned`: a centred window's
position never becomes absolute unless someone drags it, and gating the report on absolute meant a
window nobody moved never remembered how big it was.

**Connect** (`ConnectScreen`, ⌘C or ⌘+ on the Devices page, or File › Connect Device…) — the Swing `ConnectDialog`, laid out the same:
a table of every wireless device (✓, Name, IP, Port, Status, Last Connected), the ones connected now
first and then the remembered ones, newest first. The tick connects or disconnects (with a confirm);
right-click deletes a remembered one. Under it IP, Port and **Code**: a code turns Connect into Pair,
which looks the pairing port up from the adb server's mDNS (the typed port is the fallback), pairs,
then connects on the port the device advertises — or the typed one, or any port that address used
before. The line under the fields is centered: a green tip that port and code are alternatives, or
the last error or progress note in its place. A connect adb answers with "failed to authenticate" waits up to a minute for Allow, watched
on the live list rather than polled. Nothing else in the window polls: names and states arrive from
`DeviceManager.devices`. Devices are remembered automatically — anything with a `host:port` serial
that comes online is added, and stamped with a new Last Connected each time it comes back.

⌘C is bound in `AppShell` as a bubbled key event, not a menu-bar shortcut: a text field consumes ⌘C
for copy before it gets there, and it only fires on Devices because ⌘C means copy on Logs and Files.
⌘+ is File › Connect Device…'s shortcut, held only while Devices is up (on Logs it's the font size),
and `AppShell` takes it too: "⌘+" is ⌘⇧= on most layouts, which AWT reports as Equals, not Plus.
**⌘,** opens Settings the mac way — `Desktop.setPreferencesHandler`, so it is the app menu's own
Settings… item and works from any window; elsewhere it is File › Settings… on Ctrl+,. Both go through
`PageManager.openSettings`, which opens the dialog over the window last in front.

Two buttons under it open windows of their own (`ConnectDialogs.kt`). **Pair with QR Code** is
`QrCodeDialog`: a `PairingSession`, the phone's, through the adb server — closing the window stops
it, and pairing closes it with a toast. **Connect Remote Server** is `RemoteServerDialog`: the saved
Device Manager servers, the tick attaching or detaching each (several at once), with Add Server,
Paste Connection, Edit and Remove. Adding connects first, so a bad token says so in the form rather
than leaving a dead row. Status is Connected, Connecting…, Disconnected, or Not responding for a
ticked server whose last `/api/info` poll failed. No colour column and no name field: `SavedServer` has no colour, and the
name is whatever `/api/info` says.

**Logs** (`LogsScreen`) — two rows of controls over the table. The first: search and the filter box
side by side, each one's icon (magnifier, funnel) opening a panel of its syntax, Level ≥
(one button showing the lowest level shown as a letter in its level's colour, clicked for a menu of the five —
five buttons took the width the two boxes need), Pause and Save… as icons named in their tooltips, and ⋯ for Clear
log, Horizontal scrolling and text size. **Save…** asks what first — Selected lines (only for more
than one), Visible lines, or the Entire log buffer (`LogsSource.all`) — then the native save dialog
(`pickSaveFile`, starting in the folder the last save went to, `AppPref.LOGS_SAVE_DIR`, else
Downloads), then says where it went with Open and Show in Finder / Explorer. The second: the
filters that are on, as pills. The two rows are one card hanging off the open tab (`joinedCard`, as
Files does), the table is a card of its own under it, both inset by the page gutter, and under them
a plain status line: N of M lines shown and filters on — not the device, which the open tab
already names — and on the right that Pause is keeping new lines or that nothing is arriving, then
the Tooltip and Auto-scroll switches — the two flipped while reading, kept by the text
they act on. It is a tab of the Logs page, and what it is showing — filters, search, scroll, Auto Scroll — lives in the tab's
`LogsView`, so leaving a tab and coming back finds it as it was.

Three things carry most of its usefulness:

- **The whole row takes the level's colour** (the Swing app's exact values: blue verbose, green info,
  orange warn, red error), not just the level cell. At 30,000 lines that cell is four pixels of a
  screen you are scanning; colouring the message is what makes an error findable. Warnings and
  errors also get a translucent ground (`logRowTint`, through `DataTable`'s `rowTint`), so a run of
  them is a block you can see while scrolling fast; selection draws over it.
- **A cut-off value looks cut off.** Log cells clip rather than ellipsize, and the Date and App
  columns lose their **start** (`Modifier.keepEnd`), so a narrow column still shows the time and the
  package's last segment. The Thread column shows `-` for a process's main thread (tid = pid).
- **Horizontal scrolling is a setting** (`AppPref.LOGS_SCROLL_SIDEWAYS`, in ⋯). On, the table
  scrolls across columns wider than it; off, `DataTable`'s `scrollsSideways = false` stretches or
  shrinks the last column — the message — to end at the table's edge, and nothing scrolls.
- **Auto Scroll is a mode.** It follows the tail until something the user did says stop — scrolling
  up, or picking a line. A log that yanks you back to the tail the moment you look at something is
  unusable; one that quietly stops following because a frame landed badly is worse (see below).
- **The filters that are on are pills, joined by AND.** + Add filter opens a panel of every saved
  filter — a tick box, its name with its rules in words under it, ✎ to edit, 🗑 to delete after a
  prompt — with New filter and
  Done under them. It stays open while ticking, and ticking several combines them: the AND the Swing
  app applies to a multi-selection in its filter list, said out loud between the pills. Clicking a pill edits it; right-clicking a saved one
  offers edit, duplicate and delete. The Swing app's five built-ins ("All Messages", "Log Level …+")
  are the level menu now; `level:D+` is still the syntax under them.
- **Everything is ANDed:** the level floor, each saved filter that's on, each quick filter and the
  filter box. A
  saved pill counts its rules, and a quick one reads as words (`tag is not "Choreographer"`, the app
  by name) rather than as its expression. Clear filters leaves the level alone.
- **Pause stops showing, not reading.** `LogsSource.setPaused` stops publishing `entries` while the
  stream and the buffer carry on, so Resume shows everything that arrived meanwhile. A stream that
  has ended — the device went away — is started again by Resume, from the last line it already has.
  A new log starts 10 minutes back rather than at the start of the device's buffer.
- **The right-click menu is about the cell that was clicked.** A heading names it (`TAG ·
  Choreographer`, the app by process name), then the filters, then the copies: Show only, Hide and
  New filter from this… on tag, app and thread; Show only / Hide lines containing this on the message;
  that level and above on the level; nothing on the date. Then Copy *that column's value*, Copy line,
  and View message. Show only and Hide are **quick filters** — a dashed pill, this tab's alone and
  not saved; clicking it opens the editor to save it as a filter. New filter from this… on an app
  writes the process name rather than the pid when the name is known, since a saved filter outlives
  the process; the quick filters keep the pid. A message filter is cut at the first
  `&&`, `||` or quote, which the expression syntax would read as its own.
- **The message panel is fixed, not a floating tooltip.** The Swing app pins it to the top or bottom
  edge of the table at the table's own width (`MessageTooltipPanel`, light yellow on a darker
  hairline, monospaced, 100dp cap) — a bubble that follows the cursor is either too narrow to help or
  covers the rows being compared against. It appears **only for a message that is actually clipped**,
  which `TableText` reports through `onTextLayout`.
- **The App column resolves the pid** through `ps -A -o PID,NAME`, re-read on a slow timer. logcat
  only carries the pid; resolving at *display* time rather than at parse means a name that arrives
  late appears on lines already on screen. A device reached through a Device Manager server sends the
  map down the log socket itself every few seconds (`LogBatch.processes`), so `ps` doesn't run there
  at all — asking would be a shell command on someone else's machine for an answer already on its
  way.
- **⌘+ / ⌘- / ⌘0** scale the row text, and the row height follows it — a fixed row clips bigger text.
  Handled with `onPreviewKeyEvent` on the window, since the table owns the keyboard once focused.
  **⌘Enter** toggles Auto Scroll and **⌘G / ⇧⌘G** walk the search hits, all from the same handler.
- **Search highlights, it doesn't filter** — yellow for every hit, orange for the one the cursor is
  on. A hit is only useful with the lines around it, and filtering down to the hits throws those
  away; only the level, the pills and the filter box filter. The box counts the hits (3 of 41) — off the UI thread,
  once per batch — and steps through them with ↑ ↓, Enter / ⇧Enter, ⌘G / ⇧⌘G. `tag:` and `app:`
  (the process name) look in one column. **Save as filter** opens the editor with the search as a
  rule; an `app:` search carries over as typed, since a filter on App tests the process name as
  well as the pid. That makes an App rule depend on the process table, so the tab's filter is
  re-run when the table changes — but only while a filter that's on has an App rule (`usesApp`).
- **The filter box is an expression, typed.** The same syntax as a saved filter (below), applied
  250ms after typing stops (`FILTER_SETTLE_MS`): each change re-walks the whole buffer on the UI
  thread, and a half-typed `tag:` would otherwise blank the table between keystrokes. Clearing it
  applies at once. It is the tab's own (`LogsView.filter`), counts as one of the filters on in the
  status line, and its Save as filter opens the editor and empties the box once the pill exists.
  Escape clears it while it has the keyboard, and only then.
- **Typing anywhere searches.** Any printable key with no ⌘ appends to Search and moves focus there,
  and Escape clears it — scanning a log is a two-hand job and reaching for the box first is a step
  nobody should have to take. Both typed boxes report focus back up so this doesn't fire while one of
  them already has it.

### Bugs worth remembering

**An animation clock has to start on a frame, not in a draw.** The mirror's tap and swipe marks
(`MirrorFeedback`) time themselves from `withFrameMillis`, and the first version let whichever came
first — the frame loop or a draw — start the clock. A draw usually came first, and the value it
seeded from was the state's initial `0` where a real frame time is milliseconds since boot: every
animation was born a few hundred thousand seconds old, drew one invisible frame and was swept up as
finished. Nothing appeared at all, which reads as "the overlay isn't wired up" rather than as a
clock bug. Seeding happens in the frame callback now, and an unstarted mark draws nothing.

**`Modifier.pointerInput(frame)` is a gesture detector that restarts four times a second.** The
mirror decodes a new `ImageBitmap` every 250ms, so keying the handler on it tore the handler down
mid-press: a long press never survived to its threshold, and a tap or a drag that spanned a frame
was cancelled before its up ever arrived. Key it on the *dimensions* the maths needs — `Size` and
`IntSize` compare equal frame to frame — and not on the frame itself.

**Following the tail must not be a scroll.** `scrollToItem` runs one: it takes the list's scroll
mutex and sets `isScrollInProgress`, ten times a second on a busy device. That is a scroll the user
has to win a mutex against to get anywhere with the wheel — the log sat pinned to the bottom with no
way to scroll off it — and a signal indistinguishable from one of their own. It is a
**`requestScrollToItem`** now, applied during the next measure pass, in the same pass as the rows it
is following: no mutex, no `isScrollInProgress`, and never a frame where the list is behind the tail.
Collected off the page flow rather than keyed on a value in composition, so ticking the checkbox
replays and lands on the tail without the click handler scrolling for itself.

**Auto Scroll is decided by where a scroll landed, not by which way it went.** The first version read
the sign of the delta out of a `NestedScrollConnection`, which has two ways to be wrong and neither is
visible from the call site: a platform is free to sign its wheel either way, and a delta a scrollable
dispatches raw never reaches a parent connection at all. It now asks the **layout** — is the last row
still on screen — which is the Swing wheel listener's own rule, off on the way up and back on once
the last row returns. The gate is `isScrollInProgress`, and it is the whole thing: ungated, this is
the derived version that turned itself off a moment after being clicked, because a batch grows the
list and for one frame the last row is out of view. Only a scroll of the user's own sets that flag.

**A row must never change background colour.** The banding came from a row's *index*, and an index is
not a property of a row — a log dropping its oldest line, or scrolling while following the tail,
shifts every index by one and the whole table's stripes invert. `DataTable` takes a **`stripeOffset`**:
how many rows have already fallen off the front of the list, added back to the index, so the band
rises by exactly what the index fell by and stays with its row. The log passes `LogPage.dropped`,
which is why that count travels in the same value as the entries rather than in a flow of its own —
published apart, a frame could paint the new list against the old count and invert every stripe.

The entry id was the first attempt at this, and it is **wrong**: with a filter on, the ids reaching
the table are whichever lines matched, so they skip, and parity taken from a number that skips is
banding at random — plainly visible the moment a level filter is on. The bands are painted from
`visibleItemsInfo` offsets rather than from `firstVisibleItemIndex` plus a row height, and each in the
row's **own** pixel height: the log's row height follows its font size, and a fractional Dp against a
whole number of pixels leaves a hairline of the wrong colour between one band and the next.

**Auto Scroll stops following when the buffer fills**, if the effect that follows the tail is keyed
on something that stops changing. `shown.size` is exactly that: at the cap a line arrives and the
oldest goes, so the count is constant and a `LaunchedEffect(shown.size)` never runs again — Auto
Scroll quietly stopped at the point the log got long enough to need it. Collecting the page flow has
no key to get wrong.

**A trim must not move what you are reading.** `LazyColumn` re-finds its first visible row by key when
rows come and go above it, but only within about 130 rows either side (`NearestItemsExtraItemCount`),
and a busy device sheds hundreds of lines per 100ms batch — past that window the lookup misses, the
index is kept as it was, and the log jerks forward by however many lines it dropped. `LogsScreen` puts
the row that was at the top back at the top after every batch: the row comes from `layoutInfo`, which
only changes when the table lays out and so still names the row that was on screen however many
batches have queued behind a slow frame, and it is found again by a binary search on the id — landing
on the oldest surviving line when the anchor itself has been trimmed away. `requestScrollToItem`
rather than `scrollToItem`, because it needs no coroutine and it tells the list to forget its
remembered key, so this and `LazyColumn`'s own anchoring can't both move the same row. Skipped while a
drag or a fling is running: the user's own scroll outranks it.

The other half is not trimming at all while someone is reading. `LogsSource.setHold` is on for as
long as Auto Scroll is off, and while it is on the buffer may grow `LogsSource.HOLD_LINES` past
`LOGS_MAX_LINES` (25,000 past 50,000 by default) rather than dropping its oldest line — so the lines
being read stay where they are and the history under them doesn't dissolve. It is a **budget, not a
promise**, and that is the point: a device printing thousands of lines a second would empty the heap
into a window nobody is scrolling, which is the reason the buffer is a ring in the first place. Two
consequences are visible, though the status bar no longer names the hold: the line count reads
*above* the configured buffer size while lines are held, and when the budget runs out the oldest lines
start moving again under a reader who is still there. `LogsSource.hold` still reports both. Releasing the hold gives back a whole budget in one drop, which is why the only
thing that releases it is following the tail again: the jump lands where the user is already looking.

**⌘↑ / ⌘↓** reach the oldest line held and the newest, and both *select* that line rather than only
scrolling the view, so the keys mean the same thing here as in the device list and the file
explorer. ⌘↑ is `DataTable`'s own. **⌘↓ is the log viewer's**: its `onPreviewKeyEvent` selects the
newest line and turns Auto Scroll back on, since going to the end of a log is asking to watch it —
left to the table, the selection change would turn following off and park the view on a line that
is no longer the newest a moment later. ⇧⌘↓, extending to the end, stays with the table. ⌘Enter
also toggles following, and scrolling back to the bottom re-arms it. The ⌘G jump is a
`requestScrollToItem` for the same reason the table's reveal is.

It reads `logcat -v threadtime -T <start>` over `exec:` through `adbLogcat` — or, for a device on a Device
Manager server, takes the batches that server pushes over `/ws/logs` through `remoteLogcat`; either
way what arrives is a `LogBatch`, and the window can't tell which. Both **batch lines rather than
emitting one at a time**: a busy device prints thousands a second, and an emission
per line would recompose the table thousands of times a second. The buffer is a ring of
`LOGS_MAX_LINES` (stretching by `LogsSource.HOLD_LINES` while a window reads history — see above), not a
growing list: without a cap the app runs itself out of heap in minutes.

Filtering happens on the way to the table, not in it, so turning a filter off shows what it was
hiding without re-reading the device. The expression language is the Swing app's, from its `LOGS.md`:

```
level:D          debug only          tag:HD_*      starts with
level:D*         debug and above     tag:*HD_      ends with
app:com.test     exact               tag:!HD_*     does NOT start with
msg:"hello you"  contains            *:*hello*     any field contains
```

joined with `&&`, or `||` for any-of — both can appear, `&&` binding tighter, so
`tag:A && level:E* || tag:B` is (A and error) or B. Anything that isn't a `field:pattern` term is treated as a bare `*:*text*`, so
typing a word into the box does the obvious thing without learning the syntax. `level:D*` is the one
special case — it isn't a prefix test but "D and everything more serious".

**Files** (`ExploreScreen`) — the device's filesystem on the same `DataTable`, which is the whole
reason that component is generic. Directories always sort before files whichever column is sorted;
no file manager does it any other way. Under the tab, a card joined to it (`Modifier.joinedCard`:
outlined down the sides and round the bottom, never across the top, which is the tab strip's rule)
holds two rows. First: filter this folder, a Hidden files switch (`AppPref.FILES_SHOW_HIDDEN`), a
Folder sizes switch (`AppPref.FILES_FOLDER_SIZES`), then refresh, New Folder, Upload…. Second, the selection bar: "N selected · size", then
Download (a folder comes down whole, as a folder of the same name), Install (every APK
in the selection, one after another), Rename (one item), Copy Path, Delete in red; with nothing
selected, a hint that files dragged in upload here. Under the card, two cards side by side:
**Places** — Internal storage, Download, Camera, Screenshots, Pictures, App data — with the deepest one the open folder is inside marked, then **Bookmarks** (`FileBookmarks`,
`AppPref.FILES_BOOKMARKS`: paths, shared by every device; right-click one to remove it), and the
device's storage bar under them; and the table, headed by the **path bar** as a file manager's is —
Up, the path as clickable crumbs, a pencil, then Copy Path and a bookmark toggle for the open
folder — and then its columns, which always span the card, never scrolling sideways — with Modified as `Oct 27, 10:42 AM` (the year instead of the time for an always span the card, never scrolling sideways — with Modified as `Oct 27, 10:42 AM` (the year instead of the time for an
older file), folders semibold, dot-files grey, and a folder the shell can't list
(`FileBrowser.listable`: its mode bits against the shell's `id -u`/`id -G`, asked once with the first
probe; needs `stat_v2` for the owner) grey with the read-only folder icon. A plain status line under both counts the items and
the selection, then names the device. Dragging files over the table covers it with a dashed
overlay naming the folder and the device. Dropped files go into the folder on screen — an APK too; Install is a button once it's there, and copies it to `/data/local/tmp` first,
since `pm` can't read shared storage on recent Android. Rename is `mv` and New Folder `mkdir -p`,
both through `DeviceManager.runCommand`.

**Typing a path**: the pencil, a click past the last crumb, **⌘L** or **⇧⌘G** (Ctrl on Windows and
Linux) swap the crumbs for a field holding the whole path, selected (`PathEdit`). The folders in
the part before the last `/` are listed under it as it's typed — one `FileBrowser.folders` call (a
sync LIST, symlinks counted, since `/sdcard` is one) per parent, kept until the field closes, so
the list only costs a round trip when a `/` is typed. Ten at most, filtered by what's typed after
the `/`; dot-folders only with Hidden files on or once a `.` is typed. ↑↓ pick one, Tab completes
it (and never moves focus, which would close the field), ↵ opens the pick or what's typed, and
Escape or a click elsewhere gives up. A path without a leading `/` is taken from the root. The
list is drawn over the table inside the card rather than in a `Popup`: a popup would take the
keyboard from the field, and losing focus is what closes it.

**Folder sizes** runs `du -sk` on each folder in the open one, one at a time on the listing's own
job, so sizes fill in as they come and opening another folder stops it — one `du` of the whole
folder would say nothing until its slowest child (DCIM, in `/sdcard`) was done. The status line
counts them ("Measuring folders: 3 of 11"). Answers are kept for the session per path, so Up is
instant; refresh measures the open folder again. Unmeasured folders sort as the smallest.

**Storage and Apps** are two more rows in Places, which swap the table for a view of their own
(`FilesView`, kept on the tab's `FileBrowser` with its `StorageAnalyzer`, so a tab switch doesn't
rescan). Everything is read over the shell without root:

| What | Command | Notes |
|---|---|---|
| used, free | `df /data` | the device list's read, `DeviceDetails.parseDiskSpace` |
| kinds, per-app sizes | `dumpsys diskstats` | fast, but Android's daily measurement — stale up to a day, empty on a new device |
| which apps are the user's | `pm list packages -3` | everything else diskstats lists is System |
| last used | `dumpsys usagestats \| grep lastTimeUsed=` | filtered on the device; the whole dump is megabytes. Best effort |
| trash | `find /sdcard/ -name '.trashed-*'` | MediaStore's 30-day bin |
| large files, installers | `find /sdcard/ -size +100M` / `-iname '*.apk'` | |
| adb temp | `find /data/local/tmp/ -maxdepth 1 -type f` | |

The scans run side by side and each Free up space row fills in when its own finishes. App data is
reported with its cache inside it, so Total is App size + Data. Because diskstats only measures
once a day, an action writes its effect into the report by hand (`StorageAnalyzer.adjust`) and
re-reads only `df`; Rescan reads everything again. The actions: `pm trim-caches` with a size no
device has (every app's cache), `pm clear --cache-only` (Android 14 — older devices fall back to
deleting the app's cache on shared storage), `pm archive` (Android 15), `pm uninstall` — with
`--user 0` for a preinstalled app, which `cmd package install-existing` undoes — `pm clear`,
`am force-stop`, and Download APK pulls the base APK `pm path` names.

A Files tab opens on `/sdcard/Download` when the device has one (`[ -d … ]`, since a sync LIST of a
missing folder answers with nothing rather than an error) and `/sdcard` when not; after that it
keeps the folder it was left in. A folder that isn't there says **Folder not found** rather than empty: an empty
listing is checked with the same `[ -d … ]`, so only an empty folder pays for the extra round trip.
The path still moves there, so Up and the crumbs work, and when it's a bookmark (one made on another
device, usually) the message offers Remove Bookmark. One the shell can't list (`/data/data` without root) says **No permission**
instead: the same round trip runs `ls` on it after the `[ -d … ]`, since the mode bits can pass a read
SELinux then refuses. **⌘⌫** (Ctrl+Backspace), or Delete, asks to delete the selection. **Double-click** opens a folder, and pulls a file into the download
folder and opens it with the OS's own viewer (`openLocalFile`) — a new copy each time, as Download
makes. A folder is never downloaded by a double-click; Download (bar or right-click) does it:
`find <dir> -type f` lists the tree in one round trip, then each file is pulled into
`<downloads>/<name>` (or `<name> (2)` if that exists). An empty subfolder doesn't come across.

**Scripts** (`ScriptsScreen`, desktop only) — the `.sh` (`.bat` on Windows) files in
`~/.device_manager`, the folder the Swing app reads, named from the file with underscores as spaces.
**A script runs once, with the serial of each device it runs on as `$1 $2 …`** — the Swing
app's way; looping over them, and how, is the script's job, and one with no use for devices ignores
its arguments. That run is one row in Results (named for its devices, or the script with none),
whose output shows without a click; Run again on failed runs it again on the same Runs on.
The list says under each script "Never run", "Running…" or "Last run: 5m ago" (just now, minutes,
hours, days; red when that run failed). `ScriptManager` keeps a run's last 2000 lines of output and saves each script's last run to
`scripts/last_runs.json`. **Runs on** starts at an **All devices (N)** pill — every ready device
when Run is pressed — and is the shared row otherwise: chips for the chosen devices and a + opening
the device checklist (`DevicePickerButton`, with Select all). Picking a device, or arriving from the
Devices page's Run script with its selection, turns All off; clicking the pill turns it back on. A
note counts chosen devices that aren't ready. The source shows read-only with line numbers,
unwrapped (a long line scrolls sideways), selectable (the numbers aren't — they're a Text of their
own beside the source's one) with a Copy button for the whole file. Before a script's first run the
source takes the pane, with a one-line "Never run" under it; after, source and Results split it at a
divider you drag, where it's left (`SCRIPT_SOURCE_PCT`, 35% to start, shared by every script) kept
across launches. Open in editor, Show folder and New script are the buttons; New script asks for a
name and writes a `#!/bin/bash` starter that loops over `"$@"`.

**A script can ask questions.** Output is read in chunks rather than lines; text left without a
newline for 400 ms while the script is alive is taken as a prompt (`ScriptOutput.Prompt`) and comes
up as a dialog titled with the row — dots if it mentions a password, passphrase, PIN, token or
secret. Send writes the answer and a newline to the script's stdin, and the output gets `› answer`
(dots for a secret); Not now leaves it unanswered. Prompts from several scripts queue, one at a time. A
`\r` with no `\n` is a progress line redrawing itself and never prompts. A question that ends in a
newline (`echo "press ENTER"; read`) or bash's `read -p` — which prints nothing when stdin isn't a
terminal — isn't detected; for those the output pane of a running script has a reply field whose Enter
sends a line, empty or not.

**The output pane is one `Text`, not a `LazyColumn` of lines.** `SelectionContainer` can't survive
the selectable holding a selection's anchor going away: with a lazy list, dragging or shift-clicking
after that line had scrolled off or been replaced by the next run threw `NoSuchElementException:
Cannot find value for key` from inside Compose and took the app down. Output is capped at 2,000
lines a device, so laying it all out is affordable; the pane is keyed by device and run start, so a
new run drops the old selection. At the right end of its "Output · device" title, a wrap toggle
(`RUN_OUTPUT_WRAP`, on to start; off scrolls sideways) and a copy button that copies the whole
output, not only what is on screen. The device rows and the output split at a divider you drag
(`RUN_RESULTS_PCT`, 50% to start), one setting shared by Commands and Scripts. On Commands the
saved and recent list down the left is dragged wider or narrower too (`COMMAND_LIST_WIDTH`, 300 dp to
start, between `Dimens.splitterMin` and `splitterMax`).

`ScriptHost` is the `expect`: `supported` is false on Android and iOS, so the sidebar leaves the page
out. On desktop a script runs through its own `#!` interpreter when that file exists, else
`/bin/sh` — through an interpreter either way, so a missing `+x` doesn't matter, and by its own
because macOS's `/bin/sh` prints `echo -n` literally. stdout and stderr are merged, the usual homes
of `adb` go in front of `PATH` (an app started from the Dock gets launchd's bare one), so plain
`adb` works in a script (`$ADB`, which the Swing app set, is not set); `ANDROID_ADB_SERVER_ADDRESS` is set when the app reads a remote adb server. **Open in editor** uses
Settings › General › Script editor when set (`open -a` on a Mac); otherwise `open -t` on a Mac —
checked before `Desktop.edit`, which macOS claims to support but which opens a `.sh` in the terminal
and runs it — `Desktop.edit` elsewhere, then notepad / `xdg-open`. Stopping a run kills its
processes, drops its prompts, and marks what was still going as failed. Downloads land in the app's own `downloads` folder rather than
behind a native save dialog — a file chooser is an `expect`/`actual` per platform, and every download
here is one someone is about to look at anyway. `pullFile` is new on `DeviceTransport`; it returns
the whole file rather than a channel, which is enough until something needs to pull a video.

**Message Viewer** (`MessageScreen`) — log lines in a window of its own, opened by double-click or
⇧⌘V. The text is an editable field. The Swing toolbar: **Restore** (back to the text as it opened,
undoing formatting and edits), **Wrap ON/OFF**, **Auto Format ON/OFF** (pretty-print the JSON on
open) and **Edit** (write the text as it stands to `messages/` and open it with `editLocalFile`, the
OS's default editor). Each button has a tooltip, and grows past `toolbarButtonWidth` rather than
cutting its label off. Both toggles are remembered. `TextUtils.formatJson` is a character walk rather than parse-and-re-serialise, because
the input is a log *sentence* with a payload in the middle and the prose either side has to survive.

**Device Details** — no longer a window. On the desktop every property is in the Devices page's
details panel (`DeviceDetailsPanel`), opened by the Details toggle, a row's Device Details item or the
tray; each row copies its value on click, with a copy icon on hover and a toast naming what it took,
and the panel scrolls back to the top when another device is selected. The phone's sheet draws the
gauges and properties from `DeviceStatus` and `DeviceDetails` in `DeviceInfoScreen.kt`; the
properties fold, remembered in `AppPref.INFO_COLLAPSED`, alongside the sheet's Commands section.

**Settings** (`SettingsDialog`) — and one section with no Swing equivalent: **which transport the
device list reads from**. That app is always a client of a local adb server; this one can also point
at a server across the LAN, or at another instance's HTTP API. A remote URL wins when one is set,
because it is a deliberate choice where the adb host always has a default.
`DeviceManager.transportFromSettings()` is read once at startup and again whenever Settings changes
it — and it describes **one** of the connections the app holds, so `applySettings()` replaces that
one and leaves any Device Manager servers connected from the device list where they are.

### Installing, and files dragged in

`InstallManager` puts a local file onto several devices at once — an APK installs, anything else is
copied to `/sdcard/Download`. **`pm install` can only read a path on the device**, so an APK is
pushed to `/data/local/tmp` first and removed afterwards; `adb install` does the same thing and just
hides it. `-r -d` so a reinstall keeps its data and a downgrade is allowed, which is what makes it
useful for iterating on a build.

`pm install` gets `AdbStream.INSTALL_MS` (5 minutes) rather than the 15 seconds every other command
gets: it doesn't answer until dexopt is done, and a big APK on a busy device can take longer than
15s. Files › Install, for an APK already on the device, gets the same. `InstallManager`'s runs with `2>&1` because pm writes `Error:` lines to stderr. A failure's line in the
summary carries the device's serial as well as its name, since a bench is mostly one model, and its
reason is pm's last line or the adb error (a timeout, a device that dropped). It is never blank.

A send is **one bar from start to finish**, whatever it holds: every file on every device, two steps
each (pushed, installed), under a label that names the file and the device or the count of them.
`installBytes` therefore runs its commands through `exec`, not `runCommand`, which would post a
status line of its own over the bar; `DeviceManager.whileBusy` still marks the row being worked on.
History gets the result alone, with each device's outcome in its detail. The push
itself reports no progress, so one device's bar goes 0, 50, done.

**Installs, copies, uploads, downloads, deletes and renames each log a line before and a line after**:
the file and its size, each device's name and serial, then how many worked and how long it took.

The local-file platform seams, all no-ops on mobile — the save, open and reveal ones came later, with saving a log:

| | Desktop | Why |
|---|---|---|
| `pickLocalFiles` | `java.awt.FileDialog` | maps to a real `NSOpenPanel` on macOS; `JFileChooser` draws its own and looks like nothing else on the machine. Its extension filter is advisory on some platforms, so the result is filtered again |
| `readLocalFile` | `java.io` (`jvmCommonMain`) | `StorageManager` is rooted at the app's own folder; an APK is anywhere |
| `pickSaveFile` / `writeLocalFile` | `FileDialog` in SAVE mode / `java.io` | a saved log goes where the user picks, not into the app's folder; the native dialog asks before replacing |
| `openLocalFile` / `revealLocalFile` | `Desktop.open` / `Desktop.browseFileDirectory`, `explorer /select,` on Windows | the saved-log dialog's Open and Show in Finder |
| `editLocalFile` | `Desktop.edit`, falling back to `Desktop.open` | the status bar's version opens the app's log in an editor — `open` gives a `.log` to Console |
| `Modifier.fileDropTarget` | `dragAndDropTarget` + AWT `javaFileListFlavor` | `shouldStartDragAndDrop` checks for files, so text dragged from another app falls through rather than being swallowed. A drop doesn't activate the app it lands in, so the drop itself brings its window forward — `toFront`, plus `Desktop.requestForeground` on macOS, where `toFront` only orders windows within the app |

`pushFile` is new on `DeviceTransport`, over `AdbSync.push`.

## Phases

Each phase compiles on all three targets and leaves the app usable.

1. ~~**The device screen.**~~ **Done.** `ui/components/DataTable.kt` (generic; keyboard, multi-select, sortable, resizable),
   `data/DeviceColumn.kt`, `manager/DeviceTableState.kt` (order/hidden/widths/sort, all persisted),
   `ui/screen/DeviceScreen.kt`. The 91 icons came across from the Swing app as
   `composeResources/drawable`. Mirror, screenshot and refresh are wired; every other toolbar button
   is drawn disabled, so the toolbar is the real shape rather than a stub. The phone's
   `DeviceListScreen.kt` came across in the same phase — see [MOBILE-UI.md](MOBILE-UI.md).
2. **Device actions.** Right-click / long-press menu: details, copy field, rename, custom fields,
   reconnect, disconnect. All are `exec` calls that already work.
3. ~~**Connect.**~~ **Done.** The phone's half is in [MOBILE-UI.md](MOBILE-UI.md); the desktop's is
   the Swing `ConnectDialog`, `QrCodeDialog` and `RemoteServerDialog` — see Connect above.
4. **File explorer.** `AdbSync` already lists, stats, pulls and pushes — this is a `DataTable` and a
   path bar on top of it.
5. **Log viewer.** `logcat` over `exec:`, plus the Swing app's filter syntax.
6. **The tray menu**, submenu form.
7. **Everything else** — stats, install, input, scripts, share server.

## Deliberately later

- **scrcpy and screen recording.** Both shell out to external binaries in the Swing app; see
  PORT-PLAN.md for why that route isn't coming across.
- **Tier III live video.** ~70% of the total work, per ADB-TRANSPORTS.md.
- **Logs-only mode.** A whole second app shape; not worth carrying until the log viewer exists.
