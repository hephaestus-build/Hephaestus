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
3. **Your teams** lists the teams your account can use across workspaces.
4. Use **Sign out** to end the connection. If it has already ended, use **Reconnect**.

If Hephaestus asks you to review a notice, open it in your browser. After you finish, return to Figma and select **Try again**.

### Limits

When refreshing, a panel never sends a token it knows is spent. Two open Figma files share storage and can try to refresh at the same time.
If Hephaestus detects that a refresh token was used twice, it ends the session. Both panels then ask you to reconnect.
The panels send tokens only to your Hephaestus instance, so this race does not expose them elsewhere.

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
