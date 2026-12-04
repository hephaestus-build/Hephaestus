# Figma plugin

The Hephaestus host for FigJam and Figma Design.
It shows what a selection holds and, on **Preview**, exactly what a review request would send.
Request review opens Hephaestus in your browser so you can connect the plugin to a team project.
The plugin keeps no review or chat of its own.
It is not published.

## Build and import for development

1. Run `vp run build:figma-plugin`. It writes `figma-plugin/dist/code.js` and `figma-plugin/dist/ui.html`.
2. In the Figma desktop app, select **Plugins → Development → Import plugin from manifest…** and choose `figma-plugin/manifest.json`.
3. Open it from **Actions**: search for "Hephaestus".

The build uses `https://hephaestus.build` by default.
For a staging development import, run `HEPHAESTUS_PLUGIN_ORIGIN=https://staging.hephaestus.build vp run build:figma-plugin`.
For a local development import, run `HEPHAESTUS_PLUGIN_ORIGIN=http://localhost:3000 vp run build:figma-plugin` with the port of your instance.
Make a development copy of the manifest beside `dist/` and add your origin to its `devAllowedDomains` before importing it.
Keep that manifest out of version control.

## Rules the code keeps

- Opening the panel reads only counts of the selection. Nothing is sent from the file before **Submit**.
  This version connects to Hephaestus and previews the selection. **Submit** comes in a later version.
- **Preview** captures a FigJam selection as a `figma-selection/1` document: sections, tables and their cells, sticky notes, shapes, text and connectors.
  The member sees that document, and Hephaestus stores exactly those bytes.
  Hidden layers, the contents of a hidden section, and images, media, embeds, stamps, widgets and drawings, are counted and left out.
  Colour, authors, comments and plugin data are never read, and a note gets no table position from where it sits.
- The team grant lives only in the panel's memory, never in `clientStorage`, the file, plugin data or relaunch data. Closing the plugin forgets it. The server ends it after 60 minutes, or when the member revokes it in Settings.
- Every relaunch and plugin-data call checks that the node has the method. Some FigJam table nodes lack them, and an unguarded call throws.
- The only thing the plugin writes into a file is the **Review with Hephaestus** relaunch button, when a person sets up the file.

## Generated client

`src/api/**` is generated from `server/openapi.yaml` and holds only the host API: the operations with the `Host` tag (ADR 0166).
`vp run generate:api:client` regenerates it with the webapp's and the extension's clients.
Never edit it by hand.

Tests run with the tooling suite: `vp run test:tooling`.
