import { createPairing, redeemPairing } from "./host-api.ts";
import type { MainMessage, PreviewRequest } from "./messages.ts";
import type { HostKind } from "./pairing-data.ts";
import { createPairingFlow, type PairingState } from "./pairing-flow.ts";
import { createCodePair, formatUserCode } from "./pairing.ts";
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
	if (result.kind === "NOT_FIGJAM") {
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

const pairingStatus = byId("pairing-status", HTMLParagraphElement);
const pairingCode = byId("pairing-code", HTMLElement);
const requestReview = byId("request-review", HTMLButtonElement);
const reopenPairing = byId("pairing-reopen", HTMLButtonElement);
const cancelPairing = byId("pairing-cancel", HTMLButtonElement);

const PAIRING_TEXT = {
	IDLE: "",
	CREATING: "Starting your request…",
	CREATE_FAILED: "Could not start your request. Try again.",
	RATE_LIMITED: "Too many requests. Wait a moment, then try again.",
	NO_WEB_CRYPTO: "This Figma version cannot connect: it lacks Web Crypto.",
	WAITING: "Your browser opened Hephaestus. Pick this code there, then choose your team project.",
	ENDED: "This request ended in the browser. Request review again.",
	EXPIRED: "This request expired. Request review again.",
	FAILED: "Could not connect to Hephaestus. Request review again.",
} satisfies Record<Exclude<PairingState["kind"], "CONNECTED">, string>;

function renderPairing(state: PairingState) {
	const { kind } = state;
	if (kind === "CONNECTED") {
		const { account, team, workspace } = state.grant;
		// The grant lives only in this panel's memory: closing the plugin forgets it, and the server ends it after 60 minutes.
		pairingStatus.textContent = `Connected as ${account.name} to ${team.name} in ${workspace.name}. Closing the plugin forgets this connection.`;
	} else {
		pairingStatus.textContent = PAIRING_TEXT[kind];
	}
	pairingCode.textContent = kind === "WAITING" ? formatUserCode(state.pending.userCode) : "";
	requestReview.hidden = kind === "WAITING" || kind === "CONNECTED" || kind === "NO_WEB_CRYPTO";
	requestReview.disabled = kind === "CREATING" || kind === "RATE_LIMITED";
	if (kind === "CREATE_FAILED" || kind === "RATE_LIMITED") {
		requestReview.textContent = "Retry";
	} else if (kind === "ENDED" || kind === "EXPIRED" || kind === "FAILED") {
		requestReview.textContent = "Request review again";
	} else {
		requestReview.textContent = "Request review";
	}
	reopenPairing.hidden = kind !== "WAITING";
	cancelPairing.hidden = reopenPairing.hidden;
}

const pairing = createPairingFlow({
	codePair: async () => createCodePair(globalThis.crypto),
	create: createPairing,
	redeem: redeemPairing,
	now: Date.now,
	schedule(run, delay) {
		const timer = setTimeout(() => {
			void run();
		}, delay);
		return () => clearTimeout(timer);
	},
	open(pairingId) {
		parent.postMessage({ pluginMessage: { type: "pairing-open", pairingId } }, "*");
	},
	render: renderPairing,
});
let hostKind: HostKind | undefined;
requestReview.addEventListener("click", () => {
	if (hostKind !== undefined) {
		void pairing.start(hostKind);
	}
});
reopenPairing.addEventListener("click", () => pairing.reopen());
cancelPairing.addEventListener("click", () => pairing.cancel());

globalThis.addEventListener(
	"message",
	(event: MessageEvent<{ pluginMessage?: MainMessage } | null>) => {
		if (event.source !== parent) {
			return;
		}
		const message = event.data?.pluginMessage;
		if (message?.type === "selection") {
			selection.textContent = selectionText(message.summary);
			// A result or a preview of the previous selection would read as one of this one.
			relaunchStatus.textContent = "";
			preview.hidden = true;
			excluded.clear();
			headers.clear();
		} else if (message?.type === "pairing-session" && hostKind === undefined) {
			hostKind = message.hostKind;
			renderPairing({ kind: "IDLE" });
		} else if (message?.type === "relaunch") {
			relaunchStatus.textContent = RELAUNCH_TEXT[message.result];
		} else if (message?.type === "preview") {
			showPreview(message.result);
		}
	},
);

parent.postMessage({ pluginMessage: { type: "pairing-load" } }, "*");
