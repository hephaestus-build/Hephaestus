# Figma plugin

The Hephaestus host for FigJam and Figma Design.
It shows what a selection holds and, on **Preview**, exactly what a review request would send.
Preview stays in Figma. The plugin sends sign-in requests and checks which teams your account can use.
Later units show the team's authorized feedback, or link to it, through the host session (#5442).
Figma's client storage keeps the refresh token for this connection. The access token stays in panel memory.
It is not published.

## Build and import for development

1. Run `vp run build:figma-plugin`. It writes `figma-plugin/dist/code.js` and `figma-plugin/dist/ui.html`.
2. In the Figma desktop app, select **Plugins → Development → Import plugin from manifest…** and choose `figma-plugin/manifest.json`.
3. Open it from **Actions**: search for "Hephaestus".

The plugin connects to `https://hephaestus.build` by default.
For a development import that uses staging, run `HEPHAESTUS_PLUGIN_ORIGIN=https://staging.hephaestus.build vp run build:figma-plugin`.

## Connect your account

1. Select **Connect to Hephaestus** to open the pairing request in your browser.
2. In Hephaestus, choose the code shown in Figma. Return to the plugin when it confirms the connection.
3. Use **Sign out** to end the connection. If it has already ended, use **Reconnect**.

If Hephaestus asks you to review a notice, open it in your browser. After you finish, return to Figma and select **Try again**.

If the panel is open in two Figma files at once, one of them can ask you to reconnect.
Figma shares plugin storage across files, and it cannot check and save a connection in one step.
The panel sends tokens only to your Hephaestus instance. It skips any refresh token it finds already marked as spent, even after you reopen the panel.
If two panels start refreshing at the same time and an older request reaches Hephaestus after a second refresh, Hephaestus ends the session. Both panels then ask you to reconnect.

## Rules the code keeps

- Opening the panel reads only counts of the selection. The plugin sends no selection content before **Request review**.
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

Run the plugin tests with `vp run --filter figma-plugin test`.
