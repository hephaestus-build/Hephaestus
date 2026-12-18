import { DEFAULT_SIZE, panelSize, parseUiMessage, type MainMessage } from "./messages.ts";
import { setReviewRelaunch } from "./node-capabilities.ts";
import { pairingLink } from "./pairing.ts";
import { createPreviewer } from "./previewer.ts";
import { summarizeSelection } from "./selection-summary.ts";
import { HEPHAESTUS_ORIGIN, NOTICE_LINK } from "./session-origin.ts";
import {
	createClientSessionStore,
	handleStorageCommand,
	parseSessionMessage,
	type StorageReply,
	type StorageCommand,
} from "./session-storage.ts";
import { createShowInFile, isVisibleOnPage } from "./show-in-file.ts";

/** Beside the first selected node, in canvas coordinates. The panel does not follow later moves. */
function panelPosition(): { x: number; y: number } | undefined {
	const box = figma.currentPage.selection[0]?.absoluteBoundingBox;
	return box ? { x: box.x + box.width + 16, y: box.y } : undefined;
}

function send(message: MainMessage) {
	figma.ui.postMessage(message, { origin: "*" });
}

function sendSelection() {
	send({ type: "selection", summary: summarizeSelection(figma.currentPage.selection) });
}

const preview = createPreviewer();

const showInFile = createShowInFile<SceneNode>(
	async (id) => {
		const node = await figma.getNodeByIdAsync(id);
		if (!node || node.type === "DOCUMENT" || node.type === "PAGE") {
			return null;
		}
		return node;
	},
	(node) => isVisibleOnPage(node, figma.currentPage.id),
	(nodes) => {
		figma.currentPage.selection = nodes;
		figma.viewport.scrollAndZoomIntoView(nodes);
	},
);

async function showCitation(id: number, nodes: string[]) {
	send({ type: "shown", id, result: await showInFile(nodes) });
}

/** The node types an instructor can give the relaunch button (PLUGIN-DESIGN § 1). */
const TAGGABLE: ReadonlySet<string> = new Set(["SECTION", "FRAME", "TABLE"]);

/**
 * Opens the Hephaestus panel for the current selection. The plugin opens it when it starts; the FigJam widget opens
 * it from a click, after it selects the section that holds the widget.
 */
export function openPanel(): void {
	const position = panelPosition();
	figma.showUI(__html__, {
		...DEFAULT_SIZE,
		themeColors: true,
		title: "Hephaestus",
		...(position === undefined ? {} : { position }),
	});
	const sizeKey = "hephaestus-panel-size";
	let resized = false;
	let saved = Promise.resolve();
	async function restoreSize() {
		try {
			const size = panelSize(await figma.clientStorage.getAsync(sizeKey));
			if (size && !resized) {
				figma.ui.resize(size.width, size.height);
			}
		} catch {
			figma.notify("Could not restore the panel size.");
		}
	}
	async function saveSize(previous: Promise<void>, size: typeof DEFAULT_SIZE) {
		await previous;
		try {
			await figma.clientStorage.setAsync(sizeKey, size);
		} catch {
			figma.notify("Could not save the panel size.");
		}
	}
	void restoreSize();
	figma.on("selectionchange", sendSelection);
	sendSelection();

	const sessionStore = createClientSessionStore(
		figma.clientStorage,
		`hephaestus-host-session:${HEPHAESTUS_ORIGIN}`,
	);

	async function handleStorage(id: number, command: StorageCommand) {
		let reply: StorageReply;
		try {
			reply = { id, ...(await handleStorageCommand(sessionStore, command)) };
		} catch {
			reply = { type: "session-storage-error", id };
		}
		figma.ui.postMessage(reply, { origin: "*" });
	}

	figma.ui.on("message", (value: unknown) => {
		const session = parseSessionMessage(value);
		if (session?.type === "open-pairing") {
			figma.openExternal(pairingLink(HEPHAESTUS_ORIGIN, session.pairingId));
			return;
		}
		if (session?.type === "open-notice") {
			figma.openExternal(NOTICE_LINK);
			return;
		}
		if (session) {
			void handleStorage(session.id, session);
			return;
		}
		const message = parseUiMessage(value);
		if (message === undefined) {
			return;
		}
		if (message.type === "resize") {
			resized = true;
			const { width, height } = message;
			figma.ui.resize(width, height);
			if (message.save) {
				saved = saveSize(saved, { width, height });
			}
			return;
		}
		if (message.type === "show") {
			void showCitation(message.id, message.nodes);
			return;
		}
		if (message.type === "preview") {
			// The Design capture is a later unit (PLUGIN-DESIGN § 8, F3).
			send({
				type: "preview",
				result:
					figma.editorType === "figjam"
						? { kind: "DOCUMENT", ...preview(figma.currentPage.selection, message) }
						: { kind: "NOT_FIGJAM" },
			});
			return;
		}
		const { selection } = figma.currentPage;
		const node = selection.length === 1 ? selection[0] : undefined;
		send({
			type: "relaunch",
			result:
				node === undefined || !TAGGABLE.has(node.type)
					? "NOT_ONE_TAGGABLE_NODE"
					: setReviewRelaunch(node, message.enabled),
		});
	});
}
