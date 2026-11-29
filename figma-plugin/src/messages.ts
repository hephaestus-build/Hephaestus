import type { SelectionDocument } from "./capture.ts";
import type { RelaunchWrite } from "./node-capabilities.ts";
import type { SelectionSummary } from "./selection-summary.ts";

/** What the plugin's main thread tells the panel. A preview stays in the panel: nothing leaves the file. */
export type MainMessage =
	| { type: "selection"; summary: SelectionSummary }
	| { type: "relaunch"; result: RelaunchWrite | "NOT_ONE_TAGGABLE_NODE" }
	| {
			type: "preview";
			result: { kind: "DOCUMENT"; document: SelectionDocument } | { kind: "NOT_FIGJAM" };
	  };

/** What the panel asks the main thread. Only an explicit press in the panel sends one. */
export type UiMessage = { type: "relaunch"; enabled: boolean } | { type: "preview" };

/**
 * The panel is a separate frame, so its messages cross a trust boundary: anything that is not exactly a known message is
 * ignored.
 */
export function parseUiMessage(value: unknown): UiMessage | undefined {
	if (typeof value !== "object" || value === null || !("type" in value)) {
		return undefined;
	}
	const keys = Object.keys(value).length;
	if (value.type === "preview" && keys === 1) {
		return { type: "preview" };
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
