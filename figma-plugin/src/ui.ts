import type { MainMessage, PreviewRequest } from "./messages.ts";
import { previewOf, type PreviewRow } from "./preview.ts";
import type { SelectionSummary } from "./selection-summary.ts";

function count(value: number, one: string, many: string): string {
	return value === 1 ? `1 ${one}` : `${value.toLocaleString("en")} ${many}`;
}

/** The selection step's words (PLUGIN-DESIGN § 2, screen 1). Each says what happens next. */
function selectionText(summary: SelectionSummary): string {
	switch (summary.kind) {
		case "EMPTY": {
			return "Nothing is selected. Select the work you want feedback on.";
		}
		case "ALL_HIDDEN": {
			return "Everything selected is hidden, and hidden layers are never captured. Select visible work.";
		}
		case "UNSUPPORTED": {
			return `Hephaestus cannot read this selection yet: ${count(summary.notCaptured, "item", "items")} of a kind it does not capture.`;
		}
		case "TOO_LARGE": {
			return `This selection is too large: ${count(summary.elements, "element", "elements")}. Select at most 5,000.`;
		}
		case "READY": {
			const parts = [`${count(summary.elements, "element", "elements")} selected.`];
			if (summary.hidden > 0) {
				parts.push(`${count(summary.hidden, "hidden layer is", "hidden layers are")} left out.`);
			}
			if (summary.notCaptured > 0) {
				parts.push(`${count(summary.notCaptured, "item is", "items are")} not captured.`);
			}
			return parts.join(" ");
		}
	}
}

const RELAUNCH_TEXT: Record<Extract<MainMessage, { type: "relaunch" }>["result"], string> = {
	WRITTEN: "Done.",
	UNSUPPORTED:
		"This kind of node cannot hold a button. Members open Hephaestus from Actions instead.",
	REFUSED: "Figma did not allow the change. Members open Hephaestus from Actions instead.",
	NOT_ONE_TAGGABLE_NODE: "Select exactly one section, frame or table first.",
};

function byId<T extends HTMLElement>(id: string, kind: new () => T): T {
	const found = document.getElementById(id);
	if (!(found instanceof kind)) {
		throw new TypeError(`The panel has no ${kind.name} #${id}.`);
	}
	return found;
}

const selection = byId("selection", HTMLParagraphElement);
const relaunchStatus = byId("relaunch-status", HTMLParagraphElement);
const preview = byId("preview", HTMLElement);
const previewStatus = byId("preview-status", HTMLParagraphElement);
const previewRows = byId("preview-rows", HTMLUListElement);
const previewNotes = byId("preview-notes", HTMLUListElement);

function fill(list: HTMLUListElement, texts: readonly string[]) {
	list.replaceChildren(
		...texts.map((text) => {
			const item = document.createElement("li");
			item.textContent = text;
			return item;
		}),
	);
}

function previewStatusText(elements: number, tooLarge: boolean): string {
	if (elements === 0) {
		return "Nothing in this selection can be sent.";
	}
	if (tooLarge) {
		return "This selection is too large to send: at most 5,000 elements and 2 MiB. Select less.";
	}
	return `${count(elements, "element", "elements")}, exactly as Hephaestus would store them.`;
}

// The member's choices for this selection. A new selection starts again with everything included and no headers.
const excluded = new Set<string>();
const headers = new Map<string, { row: boolean; column: boolean }>();

function requestPreview() {
	const request: PreviewRequest = {
		type: "preview",
		excluded: [...excluded],
		headers: [...headers].map(([table, { row, column }]) => ({ table, row, column })),
	};
	parent.postMessage({ pluginMessage: request }, "*");
}

function checkbox(
	label: string,
	checked: boolean,
	disabled: boolean,
	onChange: (checked: boolean) => void,
) {
	const wrapper = document.createElement("label");
	const input = document.createElement("input");
	input.type = "checkbox";
	input.checked = checked;
	input.disabled = disabled;
	input.addEventListener("change", () => {
		onChange(input.checked);
		requestPreview();
	});
	wrapper.append(input, ` ${label}`);
	return wrapper;
}

function rowItem(row: PreviewRow): HTMLLIElement {
	const item = document.createElement("li");
	item.style.paddingInlineStart = `${row.depth * 12}px`;
	item.append(
		checkbox(row.text, row.included && !row.locked, row.locked, (checked) => {
			if (checked) {
				excluded.delete(row.id);
			} else {
				excluded.add(row.id);
			}
		}),
	);
	const { headers: choice } = row;
	if (choice !== undefined && row.included) {
		const set = (part: "row" | "column") => (checked: boolean) => {
			headers.set(row.id, { ...choice, [part]: checked });
		};
		const options = document.createElement("div");
		options.className = "headers";
		options.append(
			checkbox("First row holds headers", choice.row, false, set("row")),
			checkbox("First column holds headers", choice.column, false, set("column")),
		);
		item.append(options);
	}
	return item;
}

function showPreview(result: Extract<MainMessage, { type: "preview" }>["result"]) {
	preview.hidden = false;
	if (result.kind === "NOT_FIGJAM") {
		previewStatus.textContent =
			"Hephaestus reads FigJam boards for now. Figma Design files come later.";
		fill(previewNotes, []);
		previewRows.replaceChildren();
		return;
	}
	const { rows, notes, tooLarge } = previewOf(result.document, result.offered);
	previewStatus.textContent = previewStatusText(result.document.elements.length, tooLarge);
	previewRows.replaceChildren(...rows.map((row) => rowItem(row)));
	fill(previewNotes, notes);
}

byId("preview-show", HTMLButtonElement).addEventListener("click", requestPreview);

for (const [id, enabled] of [
	["relaunch-add", true],
	["relaunch-remove", false],
] as const) {
	byId(id, HTMLButtonElement).addEventListener("click", () => {
		parent.postMessage({ pluginMessage: { type: "relaunch", enabled } }, "*");
	});
}

globalThis.addEventListener("message", (event: MessageEvent<{ pluginMessage?: MainMessage }>) => {
	const message = event.data.pluginMessage;
	if (message?.type === "selection") {
		selection.textContent = selectionText(message.summary);
		// A result or a preview of the previous selection would read as one of this one.
		relaunchStatus.textContent = "";
		preview.hidden = true;
		excluded.clear();
		headers.clear();
	} else if (message?.type === "relaunch") {
		relaunchStatus.textContent = RELAUNCH_TEXT[message.result];
	} else if (message?.type === "preview") {
		showPreview(message.result);
	}
});
