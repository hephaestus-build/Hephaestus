// oxlint-disable-next-line import/no-unassigned-import -- The entry registers ui-button in the panel frame.
import "@ui-sdk/web/button";
import type { UiButtonElement } from "@ui-sdk/web";

import { isHostFrame } from "./bridge.ts";
import { DEFAULT_SIZE, type MainMessage, type PreviewRequest } from "./messages.ts";
import { previewOf, selectionLabel, WHOLE_TABLE_NOTE, type PreviewRow } from "./preview.ts";
import { createReviewFlow, newRequestKey } from "./review-flow.ts";
import {
	byId,
	relaunchText,
	reviewRenderer,
	showHeaders,
	showSamples,
	type ReportShow,
} from "./review-view.ts";
import type { SelectionSummary } from "./selection-summary.ts";
import { mountSession, wait } from "./session-panel.ts";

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

const selection = byId("selection", HTMLParagraphElement);
const preview = byId("preview", HTMLElement);
const previewStatus = byId("preview-status", HTMLParagraphElement);
const previewRows = byId("preview-rows", HTMLUListElement);
const previewNotes = byId("preview-notes", HTMLUListElement);
const relaunch = byId("relaunch", HTMLElement);
const relaunchStatus = byId("relaunch-status", HTMLParagraphElement);
const relaunchRemove = byId("relaunch-remove", HTMLButtonElement);
/**
 * The control shows only for a selection that carries the button. A status line shows on its own too: the reviewed
 * item may not be the selection. A new selection clears an old line.
 */
function showRelaunch(present: boolean, status = "") {
	relaunch.hidden = !present && status === "";
	relaunchRemove.hidden = !present;
	relaunchStatus.textContent = status;
}
relaunchRemove.addEventListener("click", () => {
	relaunchStatus.textContent = "";
	parent.postMessage({ pluginMessage: { type: "remove-relaunch" } }, "*");
});
let showId = 0;
let reportShow: ReportShow | undefined;
const review = reviewRenderer(document, (nodes, report) => {
	reportShow?.("cancelled");
	reportShow = report;
	showId += 1;
	parent.postMessage({ pluginMessage: { type: "show", id: showId, nodes } }, "*");
});

const { session, reloadTeams } = mountSession({
	status: byId("session-status", HTMLParagraphElement),
	action: byId("session-action", HTMLButtonElement),
	link: byId("session-link", HTMLAnchorElement),
	signOut: byId("session-sign-out", HTMLButtonElement),
	showTeams: (teams) => {
		const opening = teams !== undefined && !flow.view().visible;
		flow.setTeams(teams);
		if (opening && ready) {
			requestPreview();
		}
	},
});

// `showTeams` runs only after the session has restored, which is after this module finished.
const flow = createReviewFlow({
	session,
	render: review,
	reviewed: (report) => {
		parent.postMessage({ pluginMessage: { type: "reviewed", ...report } }, "*");
	},
	reloadTeams: () => {
		void reloadTeams();
	},
	now: Date.now,
	wait,
	newKey: () => newRequestKey(globalThis.crypto),
});

let ready = false;
byId("review-back", HTMLButtonElement).addEventListener("click", () => {
	flow.back();
	byId("review-team", HTMLSelectElement).focus();
});
for (const [id, act] of [
	["review-submit", async () => flow.submit()],
	["review-retry", async () => flow.retry()],
	["review-latest", async () => flow.showLatest()],
	["review-check", async () => flow.checkAgain()],
] as const) {
	byId(id, HTMLElement)
		.closest<UiButtonElement>("ui-button")
		?.addEventListener("action", (event) => {
			event.detail.waitUntil(act());
		});
}
byId("review-team", HTMLSelectElement).addEventListener("change", (event) => {
	if (event.target instanceof HTMLSelectElement) {
		flow.chooseTeam(event.target.value);
	}
});
byId("review-target", HTMLSelectElement).addEventListener("change", (event) => {
	if (event.target instanceof HTMLSelectElement) {
		flow.chooseTarget(event.target.value);
	}
});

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
	return `${count(elements, "item", "items")} included.`;
}

// The member's choices for this selection. A new selection starts again with everything included and the headers that
// the preview detects.
const excluded = new Set<string>();
const headers = new Map<string, { row: boolean; column: boolean }>();
// The main thread answers synchronously, in order. A newer request invalidates earlier replies.
let pendingPreviews = 0;

function requestPreview() {
	pendingPreviews += 1;
	// The choices changed, so what the member sees is not yet what would be sent.
	flow.setPreview(undefined);
	const request: PreviewRequest = {
		type: "preview",
		excluded: [...excluded],
		headers: [...headers].map(([table, { row, column }]) => ({ table, row, column })),
	};
	parent.postMessage({ pluginMessage: request }, "*");
}

/** A checkbox the list rebuild can find again, by `key`, to keep keyboard focus on it. */
function checkbox(
	key: string,
	label: string,
	checked: boolean,
	disabled: boolean,
	onChange: (checked: boolean) => void,
	hiddenPrefix = "",
) {
	const wrapper = document.createElement("label");
	const input = document.createElement("input");
	input.type = "checkbox";
	input.dataset.key = key;
	input.checked = checked;
	input.disabled = disabled;
	input.addEventListener("change", () => {
		onChange(input.checked);
		requestPreview();
	});
	wrapper.append(input, " ");
	if (hiddenPrefix !== "") {
		const prefix = document.createElement("span");
		prefix.className = "sr-only";
		prefix.textContent = hiddenPrefix;
		wrapper.append(prefix);
	}
	wrapper.append(label);
	return wrapper;
}

function rowItem(row: PreviewRow): HTMLLIElement {
	const item = document.createElement("li");
	item.style.paddingInlineStart = `${row.depth * 12}px`;
	item.append(
		checkbox(
			`${row.id}:include`,
			row.text,
			row.included && !row.locked,
			row.locked,
			(checked) => {
				if (checked) {
					excluded.delete(row.id);
				} else {
					excluded.add(row.id);
				}
			},
			"Include ",
		),
	);
	const { headers: choice } = row;
	if (choice !== undefined && row.included) {
		// The current choice, not the one this row was drawn with: a second tick can come before the next preview.
		const set = (part: "row" | "column") => (checked: boolean) => {
			headers.set(row.id, { ...(headers.get(row.id) ?? choice), [part]: checked });
		};
		const options = document.createElement("fieldset");
		options.className = "headers";
		const legend = document.createElement("legend");
		legend.className = "sr-only";
		legend.textContent = `Headers of ${row.text}`;
		options.append(
			legend,
			checkbox(`${row.id}:row`, "First row holds headers", choice.row, false, set("row")),
			checkbox(
				`${row.id}:column`,
				"First column holds headers",
				choice.column,
				false,
				set("column"),
			),
		);
		item.append(options);
	}
	return item;
}

function showPreview(result: Extract<MainMessage, { type: "preview" }>["result"]) {
	preview.hidden = false;
	selection.hidden = true;
	const heading = byId("preview-heading", HTMLHeadingElement);
	if (result.kind === "NOT_FIGJAM") {
		showHeaders(document, []);
		showSamples(document, []);
		heading.textContent = "Open a FigJam board";
		flow.setPreview(undefined);
		previewStatus.textContent =
			"Hephaestus reads FigJam boards for now. Figma Design files come later.";
		fill(previewNotes, []);
		previewRows.replaceChildren();
		return;
	}
	if (result.changed) {
		excluded.clear();
		headers.clear();
	}
	const { rows, notes, tooLarge } = previewOf(result.document, result.offered);
	showHeaders(document, rows);
	heading.textContent = selectionLabel(result.document);
	showSamples(
		document,
		result.document.elements.flatMap((e) =>
			e.kind === "sticky" && e.text.trim() !== "" ? [e.text] : [],
		),
	);
	flow.setPreview(
		result.document.elements.length === 0
			? undefined
			: { document: result.document, tooLarge, root: result.root },
	);
	const status = previewStatusText(result.document.elements.length, tooLarge);
	previewStatus.textContent = result.changed
		? `The selection changed, so your choices were cleared. ${status}`
		: status;
	// The list is drawn again on every choice: keep the focused checkbox and the scroll position.
	const focused =
		document.activeElement instanceof HTMLInputElement
			? document.activeElement.dataset.key
			: undefined;
	const scroll = previewRows.scrollTop;
	previewRows.replaceChildren(...rows.map((row) => rowItem(row)));
	previewRows.scrollTop = scroll;
	if (focused !== undefined) {
		for (const input of previewRows.querySelectorAll("input")) {
			if (input.dataset.key === focused) {
				input.focus({ preventScroll: true });
			}
		}
	}
	fill(previewNotes, result.widened === true ? [WHOLE_TABLE_NOTE, ...notes] : notes);
}

function showSelection(message: Extract<MainMessage, { type: "selection" }>) {
	ready = message.summary.kind === "READY";
	showRelaunch(message.relaunch);
	selection.hidden = false;
	selection.textContent = selectionText(message.summary);
	// A preview of the previous selection would read as one of this one.
	preview.hidden = true;
	flow.setPreview(undefined);
	excluded.clear();
	headers.clear();
	if (ready && flow.view().visible) {
		requestPreview();
	}
}

type RelaunchMessage = Extract<MainMessage, { type: "relaunch-refused" | "marked" }>;

function isRelaunchMessage(message: MainMessage | undefined): message is RelaunchMessage {
	return message?.type === "relaunch-refused" || message?.type === "marked";
}

/** What the main thread says about the button: a refused removal, or whether the reviewed item got it. */
function showRelaunchMessage(message: RelaunchMessage) {
	if (message.type === "relaunch-refused") {
		showRelaunch(
			true,
			message.by === "selection" ? relaunchText.notRemovedSelection : relaunchText.notRemoved,
		);
		return;
	}
	// The remove control keeps following the selection: the panel's view of the review must not reset here.
	showRelaunch(
		relaunchRemove.hidden === false,
		message.added ? relaunchText.added : relaunchText.notAdded,
	);
}

byId("preview-show", HTMLButtonElement).addEventListener("click", requestPreview);

globalThis.addEventListener(
	"message",
	(event: MessageEvent<{ pluginMessage?: MainMessage } | null>) => {
		if (!isHostFrame(event.source, window)) {
			return;
		}
		const message = event.data?.pluginMessage;
		if (message?.type === "shown" && message.id === showId) {
			reportShow?.(message.result);
			reportShow = undefined;
		} else if (message?.type === "selection") {
			showSelection(message);
		} else if (isRelaunchMessage(message)) {
			showRelaunchMessage(message);
		} else if (message?.type === "relaunched") {
			flow.showFeedback(message.source);
		} else if (message?.type === "preview" && pendingPreviews > 0) {
			pendingPreviews -= 1;
			if (pendingPreviews === 0 && ready && flow.view().visible) {
				showPreview(message.result);
			}
		}
	},
);

const grip = byId("resize", HTMLButtonElement);
function resize(width: number, height: number, save: boolean) {
	parent.postMessage(
		{
			pluginMessage: { type: "resize", width: Math.round(width), height: Math.round(height), save },
		},
		"*",
	);
}
grip.addEventListener("pointerdown", (start) => {
	if (!start.isPrimary || start.button !== 0) {
		return;
	}
	grip.setPointerCapture(start.pointerId);
	const x = innerWidth - start.screenX;
	const y = innerHeight - start.screenY;
	const drag = new AbortController();
	grip.addEventListener(
		"pointermove",
		(event) => {
			if (event.pointerId === start.pointerId) {
				resize(x + event.screenX, y + event.screenY, false);
			}
		},
		{ signal: drag.signal },
	);
	grip.addEventListener(
		"pointerup",
		(event) => {
			if (event.pointerId !== start.pointerId) {
				return;
			}
			if (event.screenX === start.screenX && event.screenY === start.screenY) {
				resize(DEFAULT_SIZE.width, DEFAULT_SIZE.height, true);
			} else {
				resize(x + event.screenX, y + event.screenY, true);
			}
		},
		{ signal: drag.signal },
	);
	grip.addEventListener("lostpointercapture", () => drag.abort(), { once: true });
});
grip.addEventListener("click", (event) => {
	if (event.detail === 0) {
		resize(DEFAULT_SIZE.width, DEFAULT_SIZE.height, true);
	}
});
grip.addEventListener("keydown", (event) => {
	const delta = new Map([
		["ArrowLeft", [-20, 0]],
		["ArrowRight", [20, 0]],
		["ArrowUp", [0, -20]],
		["ArrowDown", [0, 20]],
	]).get(event.key);
	if (delta) {
		event.preventDefault();
		resize(innerWidth + (delta[0] ?? 0), innerHeight + (delta[1] ?? 0), true);
	}
});
