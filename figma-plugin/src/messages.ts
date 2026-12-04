import type { RelaunchWrite } from "./node-capabilities.ts";
import { isPairingId, type HostKind } from "./pairing-data.ts";
import type { PreviewDocuments } from "./previewer.ts";
import type { SelectionSummary } from "./selection-summary.ts";

/** What the plugin's main thread tells the panel. A preview stays in the panel: nothing leaves the file. */
export type MainMessage =
	| { type: "selection"; summary: SelectionSummary }
	| { type: "pairing-session"; hostKind: HostKind }
	| { type: "relaunch"; result: RelaunchWrite | "NOT_ONE_TAGGABLE_NODE" }
	| {
			type: "preview";
			result: ({ kind: "DOCUMENT" } & PreviewDocuments) | { kind: "NOT_FIGJAM" };
	  };

/** What the panel asks the main thread. */
export type UiMessage =
	| { type: "relaunch"; enabled: boolean }
	| { type: "pairing-load" }
	| { type: "pairing-open"; pairingId: string }
	| PreviewRequest;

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
	if (value.type === "pairing-load" && keys === 1) {
		return { type: "pairing-load" };
	}
	if (
		value.type === "pairing-open" &&
		keys === 2 &&
		"pairingId" in value &&
		isPairingId(value.pairingId)
	) {
		return { type: "pairing-open", pairingId: value.pairingId };
	}
	if (
		value.type === "relaunch" &&
		"enabled" in value &&
		typeof value.enabled === "boolean" &&
		keys === 2
	) {
		return { type: "relaunch", enabled: value.enabled };
	}
	return undefined;
}
