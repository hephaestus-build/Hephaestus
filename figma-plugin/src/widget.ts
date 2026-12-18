// The main thread of the FigJam widget: the launcher card, which opens the same panel as the plugin.
import { enclosingSection, launcherCard, type LauncherApi } from "./launcher.ts";
import { openPanel, sendSelection } from "./panel-host.ts";

declare global {
	interface PluginAPI {
		/** Present when this code runs as a widget. */
		readonly widget: LauncherApi & { readonly register: (component: () => unknown) => void };
	}
}

// The build sets it to the brand mark, the same image as the panel's header.
declare const HEPHAESTUS_MARK_SVG: string;

/**
 * Opens the panel, selects the section that holds the card, and runs until the panel closes. The panel
 * opens before any await, as in Figma's widget example, which calls `showUI` in the click itself. It then hears the
 * new selection.
 */
async function openForSection(widgetId: string): Promise<void> {
	const panel = openPanel({ relaunch: false });
	try {
		const card = await figma.getNodeByIdAsync(widgetId);
		const section = card === null ? undefined : enclosingSection(card);
		if (section?.type === "SECTION") {
			figma.currentPage.selection = [section];
			sendSelection();
		} else {
			figma.notify("Move this card into a section to get feedback on that section.");
		}
	} catch {
		figma.notify(
			"Hephaestus could not select the section of this card. Select the work, then use the panel.",
		);
	}
	await panel;
}

figma.widget.register(launcherCard(figma.widget, HEPHAESTUS_MARK_SVG, openForSection));
