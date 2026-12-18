# Figma recordings

Each JSON file here is a recording of one selection in real FigJam, named `<fixture ID>.json`.
A recording holds the selected nodes as the plugin API gives them, and the capture that the plugin made of them.
The REST oracle reads the same nodes through Figma's REST API, and the recorded capture must agree with them.

All content is synthetic. A recording contains no names of people and no personal data.
Do not record a real team board.

## The recording format

`src/recording.ts` defines the format, and `parseRecording` refuses a file with any other shape or with a field that the format does not name.
A recording is one JSON object with these fields:

| Field | Value |
|---|---|
| `format` | `hephaestus-figma-recording/1` |
| `editorType` | `figjam` |
| `selection` | Each selected node with its subtree, as the plugin API gave it. A node has `id` and `type`, and each other member that the fakes model and that Figma gave: for example `characters`, `cells` of a table, `absoluteBoundingBox` and `connectorStart`. Mixed fills are the string `MIXED`. A selected table cell has no id: it is `{ "type": "TABLE_CELL", "parentId", "rowIndex", "columnIndex" }`. |
| `surfaces` | For each node type in the selection: the probed members that its first node has, and for each member read once, the type of its value or Figma's error |
| `errors` | Figma's message for each misuse that the fakes copy, for example a table method called without its table |
| `capture` | The plugin's capture of the selection (`figma-selection/1`), as the plugin sends it |

The recorder of the plugin's development build writes this format. A recording reads no plugin data and no author.

## The fixture file

Make one FigJam file for the fixtures, in a team that holds no other work.
Put every fixture on the file's one page. Keep 200 canvas units of space between fixtures.
A fixture that is a section has the fixture ID as its name.
FigJam gives a table no name that you can set, so a fixture that is a table has a text node above it with its fixture ID.
That label is never part of the selection.

Type each text exactly as the tables below show it, and use no formatting.
`⏎` is a line break in the same text (Shift+Enter).
A blank entry is an empty cell.

### `table-1x1`

A table with 1 row and 1 column, on the canvas, not in a section.

| | Column 0 |
|---|---|
| Row 0 | `Only cell` |

Select the table.

### `table-3x3-headers`

A table with 3 rows and 3 columns, on the canvas, not in a section.
Its first row and its first column hold short labels, so the capture reads them as headers.

| | Column 0 | Column 1 | Column 2 |
|---|---|---|---|
| Row 0 | `Stage` | `Plan` | `Build` |
| Row 1 | `Goal` | `Agree on the scope` | `Ship the first slice` |
| Row 2 | `Risk` | `No clear owner` | `Late feedback` |

Select the table.

### `table-3x3-empty-cells`

A table with 3 rows and 3 columns, on the canvas, not in a section.
Some cells are empty, and one cell holds two lines.

| | Column 0 | Column 1 | Column 2 |
|---|---|---|---|
| Row 0 | `Alpha` | | `Gamma` |
| Row 1 | `Delta` | `First line⏎Second line` | |
| Row 2 | | `Theta` | `Iota` |

Select the table.

### `table-in-section`

A section named `table-in-section` that holds:

- A table with 2 rows and 2 columns: `North`, `South` in row 0, and `East`, `West` in row 1.
- A sticky note `On a cell`. Put its centre in the middle of the cell at row 1, column 1 (`West`), on top of the table.
- A sticky note `Beside the table`, outside the table.

Select the section.

### `section-mixed`

A section named `section-mixed` that holds:

- A sticky note `First note`.
- A sticky note `Second note`.
- A shape with text (a rounded rectangle) `Decision`.
- A text node `Free text`.
- A connector from `First note` to `Decision`, with the label `leads to`.
- A connector from `Second note` that ends on the empty canvas inside the section, attached to nothing. Give it no label.
- A marker drawing: one stroke.
- A stamp: any stamp.

Select the section.

### `section-hidden`

A section named `section-hidden` that holds the sticky notes `Hidden one` and `Hidden two`.
Then select the section and choose **Hide section** in its context menu, so that only the section shows.

Select the section.

The oracle reads REST's `sectionContentsHidden` as the plugin API does: `true` means that the contents are hidden.
The REST spec describes the field as whether the contents are visible, and it does not say whether REST still gives the hidden children.
The oracle accepts both forms. If this fixture fails, check these semantics before you suspect the plugin.

### `cell-selected`

A table with 2 rows and 3 columns, on the canvas, not in a section.

| | Column 0 | Column 1 | Column 2 |
|---|---|---|---|
| Row 0 | `One` | `Two` | `Three` |
| Row 1 | `Four` | `Five` | `Six` |

Select only the cell at row 1, column 2 (`Six`): click the cell once, so that FigJam selects the cell and does not edit its text.
Figma gives this selection as one node of type `TABLE_CELL`, and its parent is the table.

The plugin reads a selected cell as its whole table, so the capture holds the whole table, and the oracle compares it with the REST table.
Record this fixture only with a plugin that includes that behaviour (#6840).
An older plugin captures nothing for a selected cell, and the oracle then reports that the capture lacks the table.

### `sections-nested`

A section named `sections-nested` that holds:

- A sticky note `Outer note`.
- A section named `sections-nested-inner` that holds a sticky note `Inner note` and a table with 2 rows and 2 columns: `Left`, `Right` in row 0, and `Up`, `Down` in row 1.

Select the outer section.

### `widget`

A section named `widget` that holds one widget and a sticky note `Beside the widget`.
Use the Hephaestus launcher card if your build has it. Otherwise, use any widget from the Figma Community that shows no personal data.

Select the section.

### `image`

A section named `image` that holds one image and a sticky note `Beside the image`.
For the image, use a plain PNG of one colour, 64 × 64 pixels, with no text.

Select the section.

### `board-200`

A section named `board-200` that holds 200 sticky notes, in a grid of 20 columns and 10 rows.
The notes can repeat a text: for example, make the 10 notes `Item 0` to `Item 9`, then duplicate them.

Select the section.

## Check against Figma's REST API

`node figma-plugin/rest-oracle.ts` compares each recording with `GET /v1/files/:key/nodes` for its selected nodes.
REST gives a table no row or column count, so the oracle infers them from where the cells sit: cells within 1 canvas unit of each other share a row or a column.
Every table must have those counts and the REST cell texts.
Every sticky note, shape and text must have the REST text, and every connector the REST ends.
The capture must have every node that REST shows, and nothing that REST marks hidden.
`src/rest-oracle.ts` has the rules.

The command reads two environment variables:

| Variable | Value |
|---|---|
| `FIGMA_TOKEN` | A Figma personal access token with the `file_content:read` scope, from an account that can open the fixture file |
| `FIGMA_FIXTURE_FILE_KEY` | The key of the fixture file: the part after `/board/` in its URL |

Without them, or without a recording, the command checks nothing and says why.
In CI, that run fails. A local run exits 0, so that you can run the command without the secrets.
The command follows no redirect, so the token goes to Figma's API only.

The workflow `CI / Figma plugin REST oracle` runs the command on demand on `main`, with the repository secrets of the same names.
The pull request that commits the first recordings adds a weekly schedule and the entry in `scheduled-failures.yml`.
