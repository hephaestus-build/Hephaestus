// The main thread of the FigJam widget: the launcher card, which opens the same panel as the plugin.
import { enclosingSection, launcherCard, type LauncherApi } from "./launcher.ts";
import { openPanel } from "./panel-host.ts";

declare global {
	interface PluginAPI {
		/** Present when this code runs as a widget. */
		readonly widget: LauncherApi & { readonly register: (component: () => unknown) => void };
	}
}

// The build sets it to the brand mark, the same image as the panel's header.
declare const HEPHAESTUS_MARK_SVG: string;

/** Selects the section that holds the card, opens the panel, and runs until the panel closes. */
async function openForSection(widgetId: string): Promise<void> {
	const card = await figma.getNodeByIdAsync(widgetId);
	const section = card === null ? undefined : enclosingSection(card);
	if (section?.type === "SECTION") {
		figma.currentPage.selection = [section];
	} else {
		figma.notify("Move this card into a section to get feedback on that section.");
	}
	// oxlint-disable-next-line promise/avoid-new -- Wraps Figma's close event, a callback API.
	const closed = new Promise<void>((resolve) => {
		figma.on("close", () => {
			resolve();
		});
	});
	openPanel();
	await closed;
}

figma.widget.register(launcherCard(figma.widget, HEPHAESTUS_MARK_SVG, openForSection));
