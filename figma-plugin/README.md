# Figma plugin

The Hephaestus host for FigJam and Figma Design.
After you connect, the panel previews your FigJam selection locally.
The plugin sends the selection only when you choose **Get feedback**.
It then reads your team's review of that work and shows it in the panel.
Only current members of the team can see the work and its feedback.
Figma's client storage keeps the refresh token for this connection. The access token stays in panel memory.
Maintainers can use the [publishing checklist, listing and icons](PUBLISHING.md).

## Build and import for development

Use the Figma desktop app. The browser version of Figma cannot import a development plugin.

1. Build the folder for the Hephaestus instance that you use. The command prints the path of its manifest.

   | Instance | Command | Folder |
   |---|---|---|
   | `https://hephaestus.build` | `vp run build:figma-plugin` | `figma-plugin/build/production/` |
   | `https://staging.hephaestus.build` | `vp run build:figma-plugin:staging` | `figma-plugin/build/staging/` |
   | Your local server | `vp run build:figma-plugin:local` | `figma-plugin/build/local/` |

   The local build connects to `http://localhost:<SERVER_PORT>`, with the port from your shell or `server/.env` (8080 by default).
   Run `vp run build:webapp` before you start the server, so that the server serves the pairing page.
2. In a FigJam or Figma Design file, select **Plugins → Development → Import plugin from manifest…** and choose `manifest.json` in that folder.
   The file dialog of macOS hides folders whose names start with a dot. If your checkout is in such a folder, copy the build folder to a visible folder first.
3. Open the plugin from **Plugins → Development**. It is called "Hephaestus", "Hephaestus (staging)" or "Hephaestus (local)".

The manifest has the ID that Figma assigned to the plugin. The three builds share that ID, so import one folder at a time. Do not edit the built manifest: build again instead.
After a new build into the same folder, Figma runs the new files the next time you open the plugin.

The plugin works in FigJam and Figma Design. It does not support Figma Slides or Figma Buzz: it cannot capture their content for a review.

## Connect your account

1. Select **Connect to Hephaestus** to open the pairing request in your browser.
2. In Hephaestus, choose the code shown in Figma. Return to the plugin when it confirms the connection.
3. Use **Sign out** to end the connection. If it has already ended, use **Reconnect**.

If Hephaestus asks you to review a notice, open it in your browser. After you finish, return to Figma and select **Try again**.

## Request a review

1. In FigJam, select the work. Open **Review selection** to leave out items or mark the first row or column as headers.
   When a table has headers, the panel shows your choices above **Review selection and headers**. Open it to change them.
2. Under **Team**, choose your team. The list shows your teams across workspaces.
   With one team, it is already chosen. With several, **Get feedback** stays off until you choose one.
   The plugin never picks a team from the file.
3. If the team has previous work, **Save as** lets you keep **New work** or add a version to an existing item.
   After it stores new work, the panel chooses that work, so the next submission is its next version.
   The plugin chooses no other item for you.
4. Choose **Get feedback**. The plugin sends exactly the previewed selection, then asks Hephaestus to review it.
   The button is off while the preview is missing or too large. After a change of the selection or of a choice, it stays off until the new preview shows.
   After an edit to the selected work, choose **Refresh selection** to include the edit.
   If the preview changes before the plugin has sent it, the plugin sends nothing and says so.
5. The panel shows the review in the words that Hephaestus writes: status, audience, practice, outcome, summary, problems and the elements they cite.
   It shows the newest observations. The review page of the team in Hephaestus shows all of them.
   It reads the review every 5 seconds for 2 minutes, then every 30 seconds, for at most 30 minutes. **Check again** reads it again.
6. Choose **Show in file** under a finding to select its cited elements and zoom to them. For a table cell, the plugin selects the table.
   This action is available for the latest version you sent from this panel for the current team. After you close the plugin or switch teams, it cannot verify which file the citations belong to.
   The plugin adds nothing to the board.
7. **Back to selection** shows the new selection and stops checking for updates. After a restart, choose the team and the item.
   **Show latest feedback** opens the newest review of that item.

### Come back to the feedback

After Hephaestus starts a review of a section, a frame or a table, that item carries the **Hephaestus feedback** button.
Everyone who selects it sees the button in Figma's relaunch bar, which is the same for every person.
Choose it to open the plugin on that selection.
After you connect, the panel opens the latest feedback on work that held this item, if you may read it.
Every member of the team that sent the work gets the same feedback, on any device.
If you may read no such feedback, the panel shows your selection. It does not tell whether other people have feedback on the item.
The button holds only a command name, so the file holds no team, review or feedback.
Figma lets a person remove a relaunch button from the item. The plugin has no control of its own for that.

If the work is stored but the review request fails, **Try again** repeats only the review request.
After a lost reply, choose **Get feedback** again. The plugin keeps one request key for the same selection, team and item, so Hephaestus stores one version. The key also stays when you have to reconnect in between.
A new key starts after a success, and after any change of selection, team or item.

Drag the lower right corner or focus it and use the arrow keys to resize the panel.
Figma remembers the size on this device. Click the corner or press Enter there to reset the size.

### Limits

When refreshing, a panel never sends a token it knows is spent. Two open Figma files share storage and can try to refresh at the same time.
If Hephaestus detects that a refresh token was used twice, it ends the session. Both panels then ask you to reconnect.
The panels send tokens only to your Hephaestus instance, so this race does not expose them elsewhere.

## Rules the code keeps

- Before you connect, the panel reads only counts of the selection.
- The local preview captures a FigJam selection as a `figma-selection/1` document with sections, tables and their cells, sticky notes, shapes, text and connectors.
  The member sees that document, and Hephaestus stores exactly those bytes.
  The panel shows how many items it leaves out for each reason. The stored copy also counts them by Figma node type. These counts include no names, text or IDs.
  For a hidden section, the plugin counts the types of its direct children and reads nothing below them.
  The capture reads no colour, authors, comments or plugin data. It uses a note’s position only to identify the table cell under its centre.
- The manifest asks for `dynamic-page` document access, under which Figma refuses its synchronous document APIs.
  Oxlint refuses the deprecated methods, and `src/dynamic-page.test.ts` refuses the properties that become read-only or write-only.
- Every relaunch and plugin-data call checks that the node has the method. Some FigJam table nodes lack them, and an unguarded call throws.
- After a review starts, the plugin writes two things on the item that it was for: the **Hephaestus feedback** relaunch button and a source key.
  The button holds the command name and an empty description.
  The source key is the key of the stored snapshot, in shared plugin data (`hephaestus`, `source`), so the widget can read it too.
  The panel makes a random UUID for each submission. Hephaestus stores it with a new version and returns it.
  For unchanged work, Hephaestus returns the version that already holds the document, with that version's own key.
  The plugin writes the returned key, so the node always holds the key of a snapshot that exists.
  Any plugin can read shared plugin data. The key names no team, token, person, review or feedback text.
  A new version of the item writes its key over the old one.
  A node that cannot hold the button or the key, or a refusal by Figma, leaves the review as it is.
- The button reads the key and asks `GET /api/workspaces/{slug}/host/teams/{teamId}/latest-review?source=…` for each of the member's teams in turn.
  A team answers the latest review of its item that a submission with that key went to, and only one that the team's review read lets the member read.
  The answer is the same for an unknown key, a key of another team or workspace, and a review that the member may not read.
  The panel opens the first review that a team answers. A node without a key asks nothing, and the panel shows the selection as usual.
- Figma's documentation does not say whether a duplicate, a paste or a copy of the file keeps a node's shared plugin data.
  If a copy keeps the key, its button opens the original item's latest review, labelled with the item's title and date.
  The next submission from either copy writes a new key, so from then on each finds only its own item.

## Generated client

`src/api/**` is generated from `server/openapi.yaml` and holds only the host API: the operations with the `Host` tag (ADR 0166).
`vp run generate:api:client` regenerates it with the webapp's and the extension's clients.
Never edit it by hand.

Run the plugin tests with `vp run --filter figma-plugin test`.
