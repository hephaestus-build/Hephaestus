import { isBoardKey, type StoredBoard } from "./messages.ts";

/**
 * The relaunch and plugin-data methods of a Figma node. Some FigJam table nodes and their cells have none of them, and
 * calling a missing one throws a `TypeError` inside Figma (#5406, proof 1). So every call checks for the method first.
 */
export interface CapabilityNode {
	readonly type: string;
	// Figma's own methods need their node as `this`, so the types refuse a call on a detached method.
	getRelaunchData?: (this: CapabilityNode) => Record<string, string>;
	setRelaunchData?: (this: CapabilityNode, data: Record<string, string>) => void;
	getPluginDataKeys?: (this: CapabilityNode) => string[];
	getSharedPluginData?: (this: CapabilityNode, namespace: string, key: string) => string;
	setSharedPluginData?: (
		this: CapabilityNode,
		namespace: string,
		key: string,
		value: string,
	) => void;
}

export interface NodeInspection {
	relaunchReadable: boolean;
	relaunchWritable: boolean;
	/** The relaunch commands the node holds. Only `review` is ever ours. */
	relaunchCommands: string[];
	pluginDataKeys: string[];
}

/** What the node can hold and holds now. It reads only, and never throws for a missing method. */
export function inspectNode(node: CapabilityNode): NodeInspection {
	return {
		relaunchReadable: typeof node.getRelaunchData === "function",
		relaunchWritable: typeof node.setRelaunchData === "function",
		relaunchCommands:
			typeof node.getRelaunchData === "function" ? Object.keys(node.getRelaunchData()) : [],
		pluginDataKeys: typeof node.getPluginDataKeys === "function" ? node.getPluginDataKeys() : [],
	};
}

/** The node types that carry the relaunch button after a review (PLUGIN-DESIGN § 1). */
export const TAGGABLE: ReadonlySet<string> = new Set(["SECTION", "FRAME", "TABLE"]);

/**
 * Where a page keeps its board key. Shared data, because the widget runs under its own plugin id and reads it too. Any
 * plugin can read it, and the key is random: it names no person, workspace, review or content.
 * The page ID and the name of the file stand beside it, so that a copy can be told from the original.
 */
export const SHARED_NAMESPACE = "hephaestus";
export const BOARD_KEY = "board";

type Page = CapabilityNode & { readonly id: string };

/**
 * The page's board, or undefined where it has none. Figma copies the data of a page that somebody duplicates, but gives
 * the copy another ID, so a key that was stored for another page counts as none. A duplicate of the whole file keeps the
 * page IDs, and Figma gives the file's key only to private plugins. Its name is the only sign: under another name, the
 * page gives no key until a person says whether the file is a copy.
 */
export function readBoard(page: Page, fileName: string): StoredBoard {
	const stored = storedBoard(page);
	if (stored === undefined) {
		return undefined;
	}
	return stored.fileName === fileName ? { key: stored.key } : { copyOf: stored.fileName };
}

function storedBoard(page: Page): { key: string; fileName: string } | undefined {
	let value: string | undefined;
	try {
		value = page.getSharedPluginData?.(SHARED_NAMESPACE, BOARD_KEY);
	} catch {
		return undefined;
	}
	const { key, pageId, fileName } =
		/^(?<key>\S+) (?<pageId>\S+) (?<fileName>.*)$/su.exec(value ?? "")?.groups ?? {};
	return pageId === page.id && isBoardKey(key) && fileName !== undefined
		? { key, fileName }
		: undefined;
}

function storeBoard(page: Page, fileName: string, key: string) {
	try {
		page.setSharedPluginData?.(SHARED_NAMESPACE, BOARD_KEY, `${key} ${page.id} ${fileName}`);
	} catch {
		// Each caller reads the page again.
	}
}

/**
 * Stores a person's answer about the board: this new key, or without one the key it has, under the file's name of now.
 * It does so only while the page still says what the person saw: a panel does not hear that another person was first.
 */
export function answerBoard(page: Page, fileName: string, seen: string, newKey?: string) {
	const stored = storedBoard(page);
	if (
		stored !== undefined &&
		seen === (stored.fileName === fileName ? stored.key : stored.fileName)
	) {
		storeBoard(page, fileName, newKey ?? stored.key);
	}
}

/** Gives the page the key unless it holds one, and answers the key that it gives now: none if Figma refused. */
export function claimBoardKey(page: Page, fileName: string, key: string): string | undefined {
	if (readBoard(page, fileName) === undefined) {
		storeBoard(page, fileName, key);
	}
	const held = readBoard(page, fileName);
	return held !== undefined && "key" in held ? held.key : undefined;
}

/** The one relaunch command that the plugin gives a node. Its button is named in `manifest.json`. */
export const RELAUNCH_COMMAND = "review";

/**
 * What a click on the button does. It is the same for every node and holds no data: no workspace, review or status, because
 * everyone who can see the board can read it.
 */
export const RELAUNCH_DESCRIPTION = "Opens Hephaestus on the selected work";

/**
 * Gives the node the relaunch button of the plugin. The node holds only the command and its static description. It
 * answers whether the node now holds the button. A node without the method, or a refusal by Figma, leaves the review as
 * it is.
 */
export function addReviewRelaunch(node: CapabilityNode): boolean {
	if (typeof node.setRelaunchData !== "function") {
		return false;
	}
	try {
		node.setRelaunchData({ [RELAUNCH_COMMAND]: RELAUNCH_DESCRIPTION });
		return true;
	} catch {
		return false;
	}
}

/** Whether the node carries the button of the plugin. A node without the method, or a refusal, answers no. */
export function hasReviewRelaunch(node: CapabilityNode): boolean {
	if (typeof node.getRelaunchData !== "function") {
		return false;
	}
	try {
		return RELAUNCH_COMMAND in node.getRelaunchData();
	} catch {
		return false;
	}
}

/**
 * Takes the button of the plugin off the node. An empty object removes every relaunch button of this plugin on the
 * node, and the plugin has one. It answers whether the node no longer holds the button.
 */
export function removeReviewRelaunch(node: CapabilityNode): boolean {
	if (typeof node.setRelaunchData !== "function") {
		return false;
	}
	try {
		node.setRelaunchData({});
		return true;
	} catch {
		return false;
	}
}
