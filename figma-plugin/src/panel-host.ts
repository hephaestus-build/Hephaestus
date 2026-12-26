import { DEFAULT_SIZE, panelSize, parseUiMessage, type MainMessage } from "./messages.ts";
import {
	addReviewRelaunch,
	hasReviewRelaunch,
	readSourceKey,
	RELAUNCH_COMMAND,
	removeReviewRelaunch,
	TAGGABLE,
	writeSourceKey,
} from "./node-capabilities.ts";
import { pairingLink } from "./pairing.ts";
import { createPreviewer, figjamPreview } from "./previewer.ts";
import { summarizeSelection, withWholeTables } from "./selection-summary.ts";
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

/**
 * The selection that the panel reads. `SceneNode` omits a selected table cell (`TABLE_CELL`); its `parent` is its
 * table. A page or the document is no parent that the selection can hold.
 */
function readSelection(): { nodes: SceneNode[]; widened: boolean } {
	return withWholeTables(figma.currentPage.selection, ({ parent }) =>
		parent === null || parent.type === "PAGE" || parent.type === "DOCUMENT" ? undefined : parent,
	);
}

/**
 * Whether the open panel handles the review button. Only the plugin does: its manifest names the button. The widget
 * has its own plugin ID and no button in its manifest, and Figma's docs do not say how relaunch data is scoped to a
 * plugin ID, so the widget's panel neither writes, reads nor removes the button.
 */
let withRelaunch = false;

/** Tells the panel what is selected now. The panel hears every later change through `selectionchange`. */
export function sendSelection() {
	const { nodes: selection } = readSelection();
	const [only] = selection;
	send({
		type: "selection",
		// The Design capture is a later unit (PLUGIN-DESIGN § 8, F3).
		summary: figma.editorType === "figjam" ? summarizeSelection(selection) : { kind: "NOT_FIGJAM" },
		relaunch:
			withRelaunch && selection.length === 1 && only !== undefined && hasReviewRelaunch(only),
	});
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

/**
 * After a review exists, the node it was for carries the relaunch button and the source key of its submission, and the
 * panel says whether it has the button. The file never holds the feedback or where it lives: Hephaestus answers which
 * feedback a member may read. Both writes are optional, so a node that cannot hold them never turns a created review
 * into an error.
 */
async function markReviewed(id: string, source: string) {
	let added = false;
	try {
		const node = await figma.getNodeByIdAsync(id);
		if (node !== null && TAGGABLE.has(node.type)) {
			added = addReviewRelaunch(node);
			writeSourceKey(node, source);
		}
	} catch {
		// The review stays as it is. The member opens its feedback from the panel.
	}
	send({ type: "marked", added });
}

/**
 * The panel's control for taking the button off the selected work, for any member. It clears the source key too, so
 * nothing of the plugin stays on the node. Then the selection is sent again, so the control goes away. A selection of
 * more or less than one node, and a refusal by Figma, each get their own sentence in the panel.
 */
function removeRelaunch() {
	const { nodes: selection } = readSelection();
	const [node] = selection;
	if (selection.length !== 1 || node === undefined) {
		send({ type: "relaunch-refused", by: "selection" });
		return;
	}
	if (!removeReviewRelaunch(node)) {
		send({ type: "relaunch-refused", by: "figma" });
		return;
	}
	writeSourceKey(node, "");
	sendSelection();
}

/**
 * The relaunch button opens the panel on the selected node. The panel asks Hephaestus for the latest feedback of the
 * node's source key. A node without one, such as a copy that Figma made without its shared data, asks nothing.
 */
function openRelaunched() {
	const { nodes: selection } = readSelection();
	const [node] = selection;
	if (figma.command !== RELAUNCH_COMMAND || selection.length !== 1 || node === undefined) {
		return;
	}
	const source = readSourceKey(node);
	if (source !== undefined) {
		send({ type: "relaunched", source });
	}
}

/** The run of the open panel, if any. It settles when the panel closes. */
let openRun: Promise<void> | undefined;

/**
 * Opens the Hephaestus panel for the current selection, or keeps the panel that is open. The plugin opens it when it
 * starts; the FigJam widget opens it from a click, then selects the section that holds the widget. The widget's code
 * keeps running between clicks, so a click while the panel is open keeps that panel: its handlers already hear the
 * new selection. No click's promise settles while the panel is open, because Figma ends a widget when the promise of
 * its click settles, and its docs do not say whether an earlier click's promise counts.
 */
export async function openPanel({ relaunch }: { relaunch: boolean }): Promise<void> {
	if (openRun !== undefined) {
		return openRun;
	}
	withRelaunch = relaunch;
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

	function onMessage(value: unknown) {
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
		if (message.type === "remove-relaunch") {
			if (withRelaunch) {
				removeRelaunch();
			}
			return;
		}
		if (message.type === "reviewed") {
			if (withRelaunch) {
				void markReviewed(message.node, message.source);
			}
			return;
		}
		const read = readSelection();
		send({
			type: "preview",
			result: figjamPreview(read, preview(read.nodes, message), figma.currentPage),
		});
	}

	figma.on("selectionchange", sendSelection);
	figma.ui.on("message", onMessage);
	sendSelection();
	openRelaunched();
	// oxlint-disable-next-line promise/avoid-new -- Wraps Figma's close event, a callback API.
	openRun = new Promise((resolve) => {
		function end() {
			figma.off("selectionchange", sendSelection);
			figma.ui.off("message", onMessage);
			figma.off("close", end);
			openRun = undefined;
			resolve();
		}
		figma.on("close", end);
	});
	return openRun;
}
