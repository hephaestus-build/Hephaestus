/**
 * The relaunch and plugin-data methods of a Figma node. Some FigJam table nodes and their cells have none of them, and
 * calling a missing one throws a `TypeError` inside Figma (#5406, proof 1). So every call checks for the method first.
 */
export interface CapabilityNode {
	readonly type: string;
	getRelaunchData?: () => Record<string, string>;
	setRelaunchData?: (data: Record<string, string>) => void;
	getPluginDataKeys?: () => string[];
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

/** The one relaunch command that the plugin gives a node. Its button is named in `manifest.json`. */
export const RELAUNCH_COMMAND = "review";

/**
 * Gives the node the relaunch button of the plugin. The node holds only the command name: no description, team, token
 * or review, because everyone who can see the board can read it. It answers whether the node now holds the button. A
 * node without the method, or a refusal by Figma, leaves the review as it is.
 */
export function addReviewRelaunch(node: CapabilityNode): boolean {
	if (typeof node.setRelaunchData !== "function") {
		return false;
	}
	try {
		node.setRelaunchData({ [RELAUNCH_COMMAND]: "" });
		return true;
	} catch {
		return false;
	}
}
