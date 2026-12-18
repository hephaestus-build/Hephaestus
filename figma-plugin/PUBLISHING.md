# Publish Hephaestus for FigJam

The maintainer publishes from the Figma desktop app.
An imported development plugin does not show the published icon.
Use the [128 × 128 PNG](../docs/public/img/brand/figma-plugin-icon-128.png) for the listing.
The [brand exporter](../docs/contributor/brand-assets.mdx) renders the [source SVG](../webapp/brand/hephaestus-mark.svg) at the full size of the icon.

## Listing

**Name** — Hephaestus

**Tagline** — Get feedback on your team’s work in FigJam.

**Description**

Select a board, a table or a group of sticky notes to get feedback on the practices your team uses.
For example, see how clearly your work explains who benefits from a change and who bears the cost.
Read the feedback in FigJam and use it to decide what to add next.

You need a Hephaestus account and a team that accepts board reviews.
Connect in your browser and choose the matching code.
You can check the selection and leave out notes before you send it.
Hephaestus stores the copy you send and shares the feedback with current members of your team.

## Release checklist

- [ ] Choose the audience first. Use [an internal plugin](https://help.figma.com/hc/en-us/articles/4404228629655) for one organization.
      Choose [Community](https://help.figma.com/hc/en-us/articles/360042293394) only for an approved public release.
- [ ] Check the publisher and the plugin ID. The manifest has the ID that Figma assigned to this plugin, `1715679490644501769`.
      Keep this ID for every update.
- [ ] The launcher widget needs its own ID: Figma refuses a plugin ID for a widget.
      To get one, select **Widgets → Development → New widget** in the Figma desktop app.
      Put it in `widget.manifest.json` in place of `FIGMA_WIDGET_ID_NOT_REGISTERED`. The production build makes no widget until then.
      Publish the widget from **Widgets → Manage widgets** with the same listing.
- [ ] [Build the production folder and import it](README.md#build-and-import-for-development) from the release revision.
      Check that its manifest allows network access to `https://hephaestus.build` only.
- [ ] In a test team, connect and select a sample board. Exclude one note.
      Confirm that the submitted copy omits it. Read the feedback, then sign out.
- [ ] In **Plugins → Manage plugins**, open the plugin menu and choose **Publish**.
      Enter the listing, select the category and upload the PNG.
      For Community, prepare a 1920 × 1080 cover with a sample board. Remove account and team details.
- [ ] Check the support contact, data disclosure, network access and **Publish to** audience.
      Only the maintainer submits the release. Community publication requires Figma review.
- [ ] After publication, install the published plugin from the intended audience’s account.
      Check the name and icon in the editor and repeat the sample review.
