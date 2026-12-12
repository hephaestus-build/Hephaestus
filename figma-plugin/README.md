# Figma plugin

The Hephaestus host for FigJam and Figma Design.
It shows what a selection holds and, on **Preview**, exactly what a review request would send.
It sends nothing yet.
Later units show the team's authorized feedback, or link to it, through the host team grant (#5442).
The plugin keeps no review, chat or state of its own.
It is not published.

## Build and import for development

1. Run `vp run build:figma-plugin`. It writes `figma-plugin/dist/code.js` and `figma-plugin/dist/ui.html`.
2. In the Figma desktop app, select **Plugins → Development → Import plugin from manifest…** and choose `figma-plugin/manifest.json`.
3. Open it from **Actions**: search for "Hephaestus".

The manifest allows only `https://hephaestus.build`, and `https://staging.hephaestus.build` for a development import.

## Rules the code keeps

- Opening the panel reads only counts of the selection. Nothing leaves the file before **Request review**.
- **Preview** captures a FigJam selection as a `figma-selection/1` document: sections, tables and their cells, sticky notes, shapes, text and connectors.
  The member sees that document, and Hephaestus stores exactly those bytes.
  Hidden layers, the contents of a hidden section, and images, media, embeds, stamps, widgets and drawings, are counted and left out.
  Colour, authors, comments and plugin data are never read, and a note gets no table position from where it sits.
- Every relaunch and plugin-data call checks that the node has the method. Some FigJam table nodes lack them, and an unguarded call throws.
- The only thing the plugin writes into a file is the **Review with Hephaestus** relaunch button, on an instructor's act.

## Generated client

`src/api/**` is generated from `server/openapi.yaml` and holds only the host API: the operations with the `Host` tag (ADR 0166).
`vp run generate:api:client` regenerates it with the webapp's and the extension's clients.
Never edit it by hand.

Tests run with the tooling suite: `vp run test:tooling`.
