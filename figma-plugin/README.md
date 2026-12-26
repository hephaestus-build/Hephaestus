# Figma plugin

The Hephaestus host for FigJam.
After you connect, the panel previews your FigJam selection locally.
The plugin sends the selection only when you choose **Get feedback**.
It then reads your team's review of that work and shows it in the panel.
Only current members of the team can see the work and its feedback.
Figma's client storage keeps the refresh token for this connection. The access token stays in panel memory.
Maintainers can use the [publishing checklist, listing and icons](PUBLISHING.md).

## Build and import for development

Use the Figma desktop app. The browser version of Figma cannot import a development plugin.

1. Build the folder for the Hephaestus instance that you use. The command prints the path of its manifest.

   | Instance                           | Command                             | Folder                           |
   | ---------------------------------- | ----------------------------------- | -------------------------------- |
   | `https://hephaestus.build`         | `vp run build:figma-plugin`         | `figma-plugin/build/production/` |
   | `https://staging.hephaestus.build` | `vp run build:figma-plugin:staging` | `figma-plugin/build/staging/`    |
   | Your local server                  | `vp run build:figma-plugin:local`   | `figma-plugin/build/local/`      |

   The local build connects to `http://localhost:<SERVER_PORT>`, with the port from your shell or `server/.env` (8080 by default).
   Run `vp run build:webapp` before you start the server, so that the server serves the pairing page.

2. In a FigJam or Figma Design file, select **Plugins → Development → Import plugin from manifest…** and choose `manifest.json` in that folder.
   The file dialog of macOS hides folders whose names start with a dot. If your checkout is in such a folder, copy the build folder to a visible folder first.
3. Open the plugin from **Plugins → Development**. It is called "Hephaestus", "Hephaestus (staging)" or "Hephaestus (local)".

The manifest has the ID that Figma assigned to the plugin. The three builds share that ID, so import one folder at a time. Do not edit the built manifest: build again instead.
After a new build into the same folder, Figma runs the new files the next time you open the plugin.

The plugin captures work only in FigJam. It also opens in Figma Design, but there it only says to open a FigJam board.
It does not open in Figma Slides or Figma Buzz.

## Put the launcher card on a FigJam board

The launcher is a FigJam widget: a card on the board that says **Get feedback from Hephaestus**.
Click the card to open the Hephaestus panel for the section that holds the card.
It works only in FigJam: it opens the panel for a section, and the plugin reads only FigJam boards so far.

1. Build the folder as above. The build writes the widget to `widget/` in the same folder and prints the path of its manifest.
2. In a FigJam file, select **Widgets → Development → Import widget from manifest…** and choose `widget/manifest.json`.
3. Put the card from **Widgets → Development** into a section.
   When you click the card, the section is selected and the panel opens beside it.
   If the card is not in a section, the panel opens for the current selection.

Figma gives the widget its own client storage, apart from the plugin's.
Connect once from the card too: a connection in the plugin does not carry over.
A review that you start from the card's panel adds no **Review with Hephaestus** button: the button belongs to the plugin, and the card has its own Figma ID.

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
   When the **Review with Hephaestus** button opens feedback, the panel chooses the team of that feedback.
   Nothing else in the file picks a team.
3. If the panel finds earlier work of the team, **Save the selection as** starts at **Choose where the work goes**.
   **Get feedback** then stays off until you choose **New work** or a new version of earlier work.
   If the panel finds none, the field is hidden at first. The plugin then saves the selection as new work.
   After the plugin stores new work, the panel chooses that work, so the next submission is its next version.
   When the **Review with Hephaestus** button opens feedback, the panel also chooses the work of that feedback.
   The plugin chooses no other work for you.
4. Choose **Get feedback**. The plugin sends exactly the previewed selection and whether it is the whole page or a part of it, then asks Hephaestus to review it.
   The button is off while the preview is missing or too large. After a change of the selection or of a choice, it stays off until the new preview shows.
   After an edit to the selected work, choose **Refresh selection** to include the edit.
   If the preview changes before the plugin has sent it, the plugin sends nothing and says so.
5. The panel shows the review in the words that Hephaestus writes: status, audience, practice, outcome, summary, problems and the elements they cite.
   It shows the newest observations. The review page of the team in Hephaestus shows all of them.
   It reads the review every 5 seconds for 2 minutes, then every 30 seconds, for at most 30 minutes. It stops when the review closes.
   Until then, **Check again** reads it again. A closed review does not reopen, so the panel does not offer **Check again** for it.
6. Choose **Show in file** under an observation to select its cited elements and zoom to them. For a table cell, the plugin selects the table.
   This action is available for the latest version you sent from this panel for the current team. After you close the plugin or switch teams, it cannot verify which file the citations belong to.
   The plugin adds nothing to the board.
7. **Back to selection** shows the new selection and stops checking for updates. After a restart, choose the team and the item.
   **Show latest feedback** opens the newest review of that item.

### Come back to the feedback

When you choose **Get feedback** in the plugin on a selection that is exactly one section, frame or table, that section, frame or table gets the **Review with Hephaestus** button once Hephaestus starts the review.
The plugin writes it for every member who asks for a review: there are no roles in the plugin.
The panel then says that the button is there. If Figma refuses the button, the panel says that instead.
Everyone who selects it sees the button in Figma's relaunch bar, which is the same for every person.
Choose it to open the plugin on that selection.
After you connect, the panel opens the latest feedback on that work, if you may read it.
Every member of the team that sent the work gets the same feedback, on any device.
If you may read no such feedback, the panel shows your selection. It does not tell whether other people have feedback on the work.
The button holds only its command and the fixed text "Opens Hephaestus on the selected work".
The file holds no team, review, status or feedback.
When the selected section, frame or table carries the button, the panel shows **Remove the review button from the selected work** to every member.
It removes the button and the source key that finds the feedback.

If the work is stored but the review request fails, **Try again** repeats only the review request.
After a lost reply, choose **Get feedback** again. The plugin keeps one request key for the same selection, team and item, so Hephaestus stores one version. The key also stays when you have to reconnect in between.
A new key starts after a success, and after any change of selection, team or item. It also starts when the same selection becomes the whole page or a part of it.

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
- With each submission the plugin sends `WHOLE_PAGE` or `PART_OF_PAGE`. Hephaestus uses it to tell a review how much of the page it reads.
  For this, the preview reads the ID and the visibility of the items that lie directly on the page. It sends neither.
  `WHOLE_PAGE` needs each visible item on the page selected, no content left out by the member, no selected item of a kind that the plugin does not know, and no failed read (`pageExtent` in `src/previewer.ts`).
- The manifest asks for `dynamic-page` document access, under which Figma refuses its synchronous document APIs.
  Figma's ESLint plugin (`eslint.config.ts`) refuses those APIs. Oxlint refuses a Figma method taken off its node: Figma throws when the method runs without its node.
- Every relaunch and plugin-data call checks that the node has the method. Some FigJam table nodes lack them, and an unguarded call throws.
- The build refuses a bundle that calls `cellAt` apart from its node, which Figma refuses at run time, and a widget bundle that registers no widget when it runs (`src/bundle-checks.ts`).
- After a review starts, the plugin writes two things on the section, frame or table that it was for: the **Review with Hephaestus** relaunch button and a source key.
  The button holds the command name and a fixed description.
  The source key is the key of the stored snapshot, in shared plugin data (`hephaestus`, `source`), because Figma scopes other plugin data to one plugin ID and the widget has its own.
  The panel makes a random UUID for each submission. Hephaestus stores it with a new version and returns it.
  For unchanged work, Hephaestus returns the version that already holds the document, with that version's own key.
  The plugin writes the returned key, so the node always holds the key of a snapshot that exists.
  Any plugin can read shared plugin data. The key names no team, token, person, review or feedback text.
  A new version of the item writes its key over the old one. The panel's control removes the button and the key.
  A node that cannot hold the button or the key, or a refusal by Figma, leaves the review as it is.
- The button reads the key and asks `GET /api/workspaces/{slug}/host/teams/{teamId}/latest-review?source=…` for each of the member's teams in turn.
  A team answers the latest review of its item that a submission with that key went to, and only one that the team's review read lets the member read.
  The answer is the same for an unknown key, a key of another team or workspace, and a review that the member may not read.
  The panel opens the first review that a team answers. A node without a key asks nothing, and the panel shows the selection as usual.
- Figma's documentation does not say whether a duplicate, a paste or a copy of the file keeps a node's shared plugin data.
  If a copy keeps the key, its button opens the original item's latest review, labelled with the item's title and date.
  The next submission from either copy writes a new key, so from then on each finds only its own item.
- The launcher card keeps no synced state: everyone who can open the board can read it.
  The card reaches Figma's widget API only through `LauncherApi` in `src/launcher.ts`, which has no synced-state hook.
  The plugin and the widget open the same panel through `openPanel` in `src/panel-host.ts`.

## Generated client

`src/api/**` is generated from `server/openapi.yaml` and holds only the host API: the operations with the `Host` tag (ADR 0166).
`vp run generate:api:client` regenerates it with the webapp's and the extension's clients.
Never edit it by hand.

Run the plugin tests with `vp run --filter figma-plugin test`.
