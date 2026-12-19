import type { PreviewDocuments } from "./previewer.ts";
import type { SelectionSummary } from "./selection-summary.ts";

/** Where the feedback of a reviewed node lives. It stays on the device of the member who asked for the review. */
export interface FeedbackLink {
	workspaceSlug: string;
	teamId: string;
	itemId: number;
}

export type ShowResult = "shown" | "partial" | "missing" | "failed" | "cancelled";

/** What the plugin's main thread tells the panel. A preview stays in the panel: nothing leaves the file. */
export type MainMessage =
	| { type: "shown"; id: number; result: ShowResult }
	| {
			type: "selection";
			summary: SelectionSummary;
			/** Exactly one node is selected and it carries the plugin's relaunch button. */
			relaunch: boolean;
	  }
	/** The selection was not one node with the button, or Figma refused to remove it. */
	| { type: "relaunch-refused"; by: "selection" | "figma" }
	/** After a review: whether the reviewed section, frame or table now carries the relaunch button. */
	| { type: "marked"; added: boolean }
	| { type: "feedback"; link: FeedbackLink }
	| {
			type: "preview";
			result:
				| ({
						kind: "DOCUMENT";
						root?: string;
						/** A selected table cell was read as its whole table. */
						widened?: boolean;
				  } & PreviewDocuments)
				| { kind: "NOT_FIGJAM" };
	  };

export const DEFAULT_SIZE = { width: 400, height: 520 };

export function panelSize(value: unknown) {
	if (value === null || typeof value !== "object" || !("width" in value) || !("height" in value)) {
		return;
	}
	const { width, height } = value;
	if (
		typeof width !== "number" ||
		typeof height !== "number" ||
		!Number.isSafeInteger(width) ||
		!Number.isSafeInteger(height)
	) {
		return;
	}
	return {
		width: Math.min(800, Math.max(300, width)),
		height: Math.min(900, Math.max(320, height)),
	};
}

export type UiMessage =
	| { type: "show"; id: number; nodes: string[] }
	| ({ type: "reviewed"; node: string } & FeedbackLink)
	| { type: "remove-relaunch" }
	| PreviewRequest
	| ({ type: "resize"; save: boolean } & typeof DEFAULT_SIZE);

/** The member's choices in the preview: elements left out, and tables whose first row or column holds headers. */
export interface PreviewRequest {
	type: "preview";
	excluded: string[];
	headers: { table: string; row: boolean; column: boolean }[];
}

/** No selection the capture accepts has more ids than this (`ELEMENT_LIMIT`); an element id is at most 128 characters. */
const MAX_CHOICES = 5000;
const MAX_ID_LENGTH = 128;

/** `Array.isArray` types the items as `any`; the items of a message are unknown until each is checked. */
function isList(value: unknown): value is readonly unknown[] {
	return Array.isArray(value);
}

function isId(value: unknown): value is string {
	return typeof value === "string" && value.length > 0 && value.length <= MAX_ID_LENGTH;
}

function parseHeaders(value: unknown): PreviewRequest["headers"] | undefined {
	if (!isList(value) || value.length > MAX_CHOICES) {
		return undefined;
	}
	const headers: PreviewRequest["headers"] = [];
	for (const entry of value) {
		if (typeof entry !== "object" || entry === null || Object.keys(entry).length !== 3) {
			return undefined;
		}
		if (!("table" in entry && "row" in entry && "column" in entry)) {
			return undefined;
		}
		const { table, row, column } = entry;
		if (!isId(table) || typeof row !== "boolean" || typeof column !== "boolean") {
			return undefined;
		}
		headers.push({ table, row, column });
	}
	return headers;
}

function parsePreview(value: object): PreviewRequest | undefined {
	if (Object.keys(value).length !== 3 || !("excluded" in value) || !("headers" in value)) {
		return undefined;
	}
	const { excluded } = value;
	if (!isList(excluded) || excluded.length > MAX_CHOICES) {
		return undefined;
	}
	const ids = excluded.filter((id) => isId(id));
	const headers = parseHeaders(value.headers);
	return ids.length !== excluded.length || headers === undefined
		? undefined
		: { type: "preview", excluded: ids, headers };
}

/** The link is read back from client storage too, so the same check guards both. */
export function parseLink(value: unknown): FeedbackLink | undefined {
	if (
		typeof value !== "object" ||
		value === null ||
		!("workspaceSlug" in value && "teamId" in value && "itemId" in value)
	) {
		return undefined;
	}
	const { workspaceSlug, teamId, itemId } = value;
	return isId(workspaceSlug) &&
		isId(teamId) &&
		typeof itemId === "number" &&
		Number.isSafeInteger(itemId) &&
		itemId > 0
		? { workspaceSlug, teamId, itemId }
		: undefined;
}

function parseShow(id: unknown, nodes: unknown): UiMessage | undefined {
	if (
		typeof id !== "number" ||
		!Number.isSafeInteger(id) ||
		!isList(nodes) ||
		nodes.length === 0 ||
		nodes.length > MAX_CHOICES ||
		!nodes.every(isId)
	) {
		return undefined;
	}
	return { type: "show", id, nodes: [...new Set(nodes)] };
}

/**
 * The panel is a separate frame, so its messages cross a trust boundary: anything that is not exactly a known message is
 * ignored.
 */
export function parseUiMessage(value: unknown): UiMessage | undefined {
	if (typeof value !== "object" || value === null || !("type" in value)) {
		return undefined;
	}
	if (value.type === "preview") {
		return parsePreview(value);
	}
	const keys = Object.keys(value).length;
	if (value.type === "show" && keys === 3 && "id" in value && "nodes" in value) {
		return parseShow(value.id, value.nodes);
	}
	if (value.type === "remove-relaunch") {
		return keys === 1 ? { type: "remove-relaunch" } : undefined;
	}
	return parseRecord(value, keys);
}

/** The messages of the panel's own records: its size, and the item that a review was for. */
function parseRecord(value: object, keys: number): UiMessage | undefined {
	if (
		"type" in value &&
		value.type === "resize" &&
		keys === 4 &&
		"save" in value &&
		typeof value.save === "boolean"
	) {
		const size = panelSize(value);
		return size && { type: "resize", ...size, save: value.save };
	}
	if (
		"type" in value &&
		value.type === "reviewed" &&
		keys === 5 &&
		"node" in value &&
		isId(value.node)
	) {
		const link = parseLink(value);
		return link && { type: "reviewed", node: value.node, ...link };
	}
	return undefined;
}
