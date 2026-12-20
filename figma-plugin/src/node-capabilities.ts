import { isSourceKey } from "./messages.ts";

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
 * Where a node keeps the source key of its last submission. Shared data, because the widget runs under its own plugin
 * id and reads it too. Any plugin can read it, and the key is random: it names no person, team, review or content.
 */
export const SHARED_NAMESPACE = "hephaestus";
export const SOURCE_KEY = "source";

/**
 * Writes the key of the node's newest submission over any earlier one. An empty key removes it, as Figma documents for
 * `setSharedPluginData`. A missing method or a refusal changes nothing.
 */
export function writeSourceKey(node: CapabilityNode, source: string): boolean {
	if (typeof node.setSharedPluginData !== "function") {
		return false;
	}
	try {
		node.setSharedPluginData(SHARED_NAMESPACE, SOURCE_KEY, source);
		return true;
	} catch {
		return false;
	}
}

/** The node's source key, or undefined where it has none, cannot hold one, or holds a value of another shape. */
export function readSourceKey(node: CapabilityNode): string | undefined {
	if (typeof node.getSharedPluginData !== "function") {
		return undefined;
	}
	try {
		const value = node.getSharedPluginData(SHARED_NAMESPACE, SOURCE_KEY);
		return isSourceKey(value) ? value : undefined;
	} catch {
		return undefined;
	}
}

/** The one relaunch command that the plugin gives a node. Its button is named in `manifest.json`. */
export const RELAUNCH_COMMAND = "review";

/**
 * What a click on the button does. It is the same for every node and holds no data: no team, review or status, because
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
