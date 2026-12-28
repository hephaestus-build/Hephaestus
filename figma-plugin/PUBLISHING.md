# Publish Hephaestus for FigJam

The maintainer publishes from the Figma desktop app.
An imported development plugin does not show the published icon.
Use the [128 × 128 PNG](../docs/public/img/brand/figma-plugin-icon-128.png) for the listing.
The [brand exporter](../docs/contributor/brand-assets.mdx) makes it. The panel and the widget show the same image.

## Listing

**Name** — Hephaestus

**Tagline** — Get feedback on your work in FigJam.

**Description**

Select a board, a table or a group of sticky notes to get feedback on the practices your workspace uses.
For example, see how clearly your work explains who benefits from a change and who bears the cost.
Read the feedback in FigJam and use it to decide what to add next.

You need a Hephaestus account and a workspace with board reviews switched on.
Connect in your browser and choose the matching code.
You can check the selection and leave out notes before you send it.
Hephaestus stores the copy you send. Members of the workspace who open the board with the plugin can read its feedback.

## Real Figma check

The unit tests run the plugin against fakes of Figma's nodes. Only real Figma shows what Figma gives the plugin.
Do this check on the folder that you hand over, before a maintainer tests the plugin by hand and before each publication.
A failed step stops the hand test and the publication.

Use the Figma desktop app, a test workspace and the [fixture file](test-fixtures/README.md).
Before you start, open the console: **Plugins → Development → Show/Hide console**.
Attach the evidence to the pull request or the release issue. Do not commit it.

| Step                                                                                                                                                          | It passes when                                                                                   | Evidence                                                  |
| ------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------ | --------------------------------------------------------- |
| 1. Import [the plugin](README.md#build-and-import-for-development) and [the widget](README.md#put-the-launcher-card-on-a-figjam-board) from the built folder. | **Plugins → Development** and **Widgets → Development** show them with the name of the instance. | A screenshot of each menu                                 |
| 2. Select each fixture as its section in the fixture file says, and open the plugin.                                                                          | Each fixture shows its preview, and the console shows no error.                                  | A screenshot of each preview, and the console export      |
| 3. Choose **Connect to Hephaestus**, then choose the code in the browser.                                                                                     | The panel shows your workspaces.                                                                 | A screenshot of the panel                                 |
| 4. Select `table-in-section`, choose the workspace and choose **Get feedback**.                                                                               | The panel shows the feedback, and the elements that each observation cites.                      | A screenshot of the review                                |
| 5. Choose **Show in file** under an observation.                                                                                                              | Figma selects the cited elements.                                                                | A screenshot of the selection                             |
| 6. Close the plugin. Open it again on the same page, with nothing selected.                                                                                   | The panel shows the same feedback.                                                               | A screenshot of the review                                |
| 7. Select the reviewed item and choose **Review with Hephaestus** in Figma's relaunch bar.                                                                    | The plugin opens on that item and shows the feedback of the board.                               | A screenshot of the button and the panel                  |
| 8. Duplicate the page, and open the plugin on the copy.                                                                                                       | The panel shows no feedback.                                                                     | A screenshot of the panel                                 |
| 9. Put the launcher card into a section, then click it.                                                                                                       | The section is selected, and the panel opens for it.                                             | A screenshot of the panel                                 |
| 10. Choose **Sign out**.                                                                                                                                      | The panel asks you to connect, and it shows no feedback.                                         | A screenshot, and the console export of the whole session |

To export the console, right-click in it and choose **Save as…**.

## Release checklist

- [ ] Before the first publication, add the operations of the plugin to the API check, as [First release of another client](../docs/contributor/release-management.mdx#first-release-of-another-client) describes.
- [ ] Choose the audience first. Use [an internal plugin](https://help.figma.com/hc/en-us/articles/4404228629655) for one organization.
      Choose [Community](https://help.figma.com/hc/en-us/articles/360042293394) only for an approved public release.
- [ ] Check the publisher and the plugin ID. The manifest has the ID that Figma assigned to this plugin, `1715679490644501769`.
      Keep this ID for every update.
- [ ] Check the widget ID. Figma refuses a plugin ID for a widget, so the launcher widget has its own ID from Figma,
      `1715698529544457559`, in `widget.manifest.json`. Keep this ID for every update.
      Publish the widget from **Widgets → Manage widgets** with the same listing.
- [ ] [Build the production folder and import it](README.md#build-and-import-for-development) from the release revision.
      Check that its manifest allows network access to `https://hephaestus.build` only.
- [ ] Do the [real Figma check](#real-figma-check) on the production folder, and attach its evidence.
- [ ] In a test workspace, connect and select a sample board. Exclude one note.
      Confirm that the submitted copy omits it. Read the feedback, then sign out.
- [ ] In **Plugins → Manage plugins**, open the plugin menu and choose **Publish**.
      Enter the listing, select the category and upload the PNG.
      For Community, prepare a 1920 × 1080 cover with a sample board. Remove account and workspace details.
- [ ] Check the support contact, data disclosure, network access and **Publish to** audience.
      Only the maintainer submits the release. Community publication requires Figma review.
- [ ] After publication, install the published plugin from the intended audience’s account.
      Check the name and icon in the editor and repeat the sample review.
