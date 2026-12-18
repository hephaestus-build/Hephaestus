import { feedbackFileId, feedbackLinkKey, randomFileId } from "./feedback-link.ts";
import {
	DEFAULT_SIZE,
	panelSize,
	parseLink,
	parseUiMessage,
	type FeedbackLink,
	type MainMessage,
} from "./messages.ts";
import {
	addReviewRelaunch,
	hasReviewRelaunch,
	RELAUNCH_COMMAND,
	removeReviewRelaunch,
} from "./node-capabilities.ts";
import { pairingLink } from "./pairing.ts";
import { createPreviewer } from "./previewer.ts";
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

function sendSelection() {
	const { nodes: selection } = readSelection();
	const [only] = selection;
	send({
		type: "selection",
		summary: summarizeSelection(selection),
		relaunch: selection.length === 1 && only !== undefined && hasReviewRelaunch(only),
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

/** The node types that carry the relaunch button after a review (PLUGIN-DESIGN § 1). */
const TAGGABLE: ReadonlySet<string> = new Set(["SECTION", "FRAME", "TABLE"]);

/**
 * No key without a file ID: nothing is stored and no link is followed, so the panel opens on the selection. Only a
 * review gives the file its ID.
 */
const linkKey = (nodeId: string, create = false) =>
	feedbackLinkKey(
		HEPHAESTUS_ORIGIN,
		feedbackFileId(figma.root, create ? randomFileId : undefined),
		nodeId,
	);

/**
 * After a review exists, the node it was for carries the relaunch button. The file never holds the feedback or where
 * it lives: this device's client storage keeps the item that the node belongs to. Both writes are optional, so a node
 * that cannot hold a button, or storage that refuses, never turns a created review into an error.
 */
async function markReviewed({ node: id, ...link }: { node: string } & FeedbackLink) {
	try {
		const node = await figma.getNodeByIdAsync(id);
		if (node === null || !TAGGABLE.has(node.type)) {
			return;
		}
		addReviewRelaunch(node);
		const key = linkKey(node.id, true);
		if (key !== undefined) {
			await figma.clientStorage.setAsync(key, link);
		}
	} catch {
		// The button then opens the panel on the selection, as it does for a member who did not ask for the review.
	}
}

/**
 * The panel's control for taking the button off the selected item, for any member. It clears this device's link too.
 * Then the selection is sent again, so the control goes away. A selection of more or less than one node, and a refusal
 * by Figma, each get their own sentence in the panel.
 */
async function removeRelaunch() {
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
	try {
		const key = linkKey(node.id);
		if (key !== undefined) {
			await figma.clientStorage.deleteAsync(key);
		}
	} catch {
		// A link without a button is never followed: the button opens the link only from a selection that holds it.
	}
	sendSelection();
}

/** The relaunch button opens the panel on the latest feedback of the selected node, when this device knows the item. */
async function openRelaunched() {
	const { nodes: selection } = readSelection();
	const [node] = selection;
	if (figma.command !== RELAUNCH_COMMAND || selection.length !== 1 || node === undefined) {
		return;
	}
	try {
		const key = linkKey(node.id);
		const link = key === undefined ? undefined : parseLink(await figma.clientStorage.getAsync(key));
		if (link !== undefined) {
			send({ type: "feedback", link });
		}
	} catch {
		// The panel opens on the selection.
	}
}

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
void openRelaunched();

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

async function showCitation(id: number, nodes: string[]) {
	send({ type: "shown", id, result: await showInFile(nodes) });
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
	if (message.type === "remove-relaunch") {
		void removeRelaunch();
		return;
	}
	if (message.type === "reviewed") {
		void markReviewed(message);
		return;
	}
	const { nodes: selection, widened } = readSelection();
	const [only] = selection;
	// The Design capture is a later unit (PLUGIN-DESIGN § 8, F3).
	send({
		type: "preview",
		result:
			figma.editorType === "figjam"
				? {
						kind: "DOCUMENT",
						...(selection.length === 1 && only !== undefined && TAGGABLE.has(only.type)
							? { root: only.id }
							: {}),
						...preview(selection, message),
						...(widened ? { widened } : {}),
					}
				: { kind: "NOT_FIGJAM" },
	});
});
