import type { ShowResult } from "./messages.ts";
import type { PreviewRow } from "./preview.ts";
import type { Choice, Line, ReviewView } from "./review-flow.ts";

// Mirror only badgeVariant from outcome-defs.ts and severity-defs.ts in webapp/src/components/practice-vocabulary/.
// The open codes belong to separate vocabularies. A new severity can share an outcome's name.
/** What the panel says about the relaunch button on the reviewed item. */
export const relaunchText = {
	added:
		"The work you reviewed now has a Review with Hephaestus button. Select it to see the button.",
	notAdded: "Figma did not let Hephaestus add the review button to the work you reviewed.",
	notRemoved: "Figma did not let Hephaestus remove the button from the selected work.",
	notRemovedSelection:
		"Select one section, frame or table that has the review button, then remove it.",
} as const;

export const badgeTones = {
	outcome: new Map([
		["MET", "success"],
		["NOT_MET", "destructive"],
		["DOES_NOT_APPLY", "secondary"],
		["COULD_NOT_DETERMINE", "secondary"],
	]),
	severity: new Map([
		["CRITICAL", "destructive"],
		["MAJOR", "destructive"],
		["MINOR", "warning"],
		["TRIVIAL", "secondary"],
	]),
};

/**
 * The only way server text enters the page: each line is an element that gets `textContent`. The type allows no other
 * property, so HTML in a text stays text.
 */
export function textElements<E extends { textContent: string | null }>(
	lines: readonly Line[],
	create: (tag: Line["tag"], tone?: string) => E,
): E[] {
	return lines.map((line) => {
		const tone =
			line.tag === "span" ? (badgeTones[line.kind].get(line.code) ?? "secondary") : undefined;
		const element = create(line.tag, tone);
		element.textContent = line.text;
		return element;
	});
}

export function optionElements<E extends { value: string; textContent: string | null }>(
	choices: readonly Choice[],
	create: () => E,
): E[] {
	return choices.map(({ value, label }) => {
		const option = create();
		option.value = value;
		option.textContent = label;
		return option;
	});
}

export function byId<T extends HTMLElement>(id: string, kind: new () => T, root = document): T {
	const found = root.getElementById(id);
	if (!(found instanceof kind)) {
		throw new TypeError(`The panel has no ${kind.name} #${id}.`);
	}
	return found;
}

type HeaderRow = Pick<PreviewRow, "included" | "headers">;

export function headerSummary(rows: readonly HeaderRow[]) {
	const tables = rows.flatMap(({ included, headers }) => (included && headers ? [headers] : []));
	const withHeaders = tables.filter(({ row, column }) => row || column);
	const [first] = withHeaders;
	if (!first) {
		return "";
	}
	if (tables.length === 1) {
		if (first.row && first.column) {
			return "The first row and column hold headers.";
		}
		return first.row ? "The first row holds headers." : "The first column holds headers.";
	}
	const verb = withHeaders.length === 1 ? "has" : "have";
	return `${withHeaders.length} of ${tables.length} tables ${verb} headers.`;
}

export function showHeaders(root: Document, rows: readonly HeaderRow[]) {
	const dom = root.defaultView ?? window;
	const text = headerSummary(rows);
	byId("preview-headers", dom.HTMLParagraphElement, root).textContent = text;
	const toggle = root.querySelector("#preview summary");
	if (!toggle) {
		throw new TypeError("The selection preview has no summary.");
	}
	toggle.textContent = text === "" ? "Review selection" : "Review selection and headers";
}

export function showSamples(root: Document, notes: string[]) {
	byId("samples", HTMLElement, root).replaceChildren(
		...notes.slice(0, 3).map((text) => {
			const note = root.createElement("span");
			note.textContent = text;
			return note;
		}),
	);
}

export type ReportShow = (result: ShowResult) => void;

const showStatus = {
	shown: "Selected in the file.",
	cancelled: "",
	partial: "Some cited elements are missing or hidden on this page.",
	missing: "The cited elements are missing or hidden on this page.",
	failed: "Could not show the cited elements. Try again.",
};

/**
 * Draws the flow's view. A part that did not change is not touched, so a refresh of the review keeps focus, an open
 * list and the reading position where they were.
 */
export function reviewRenderer(
	root: Document,
	show: (nodes: string[], report: ReportShow) => void,
) {
	// A live iframe has its own element constructors. DOMParser documents use the caller's.
	const dom = root.defaultView ?? window;
	const controls = {
		section: byId("review", dom.HTMLElement, root),
		noTeams: byId("review-no-teams", dom.HTMLParagraphElement, root),
		form: byId("review-form", dom.HTMLElement, root),
		team: byId("review-team", dom.HTMLSelectElement, root),
		target: byId("review-target", dom.HTMLSelectElement, root),
		targetField: byId("review-target-field", dom.HTMLLabelElement, root),
		destination: byId("review-destination", dom.HTMLParagraphElement, root),
		submit: byId("review-submit", dom.HTMLElement, root),
		back: byId("review-back", dom.HTMLButtonElement, root),
		message: byId("review-message", dom.HTMLParagraphElement, root),
		retry: byId("review-retry", dom.HTMLButtonElement, root),
		latest: byId("review-latest", dom.HTMLButtonElement, root),
		checkAgain: byId("review-check", dom.HTMLButtonElement, root),
		announcement: byId("review-announcement", dom.HTMLParagraphElement, root),
		result: byId("review-result", dom.HTMLElement, root),
	};
	const { section, message } = controls;
	const drawn = new Map<string, string>();
	const changed = (part: string, value: unknown) => {
		const next = JSON.stringify(value);
		if (drawn.get(part) === next) {
			return false;
		}
		drawn.set(part, next);
		return true;
	};
	const setHidden = (button: HTMLButtonElement, hidden: boolean) => {
		if (hidden && section.ownerDocument.activeElement === button) {
			message.focus();
		}
		button.hidden = hidden;
	};
	const select = (element: HTMLSelectElement, choices: Choice[], value: string) => {
		if (changed(element.id, choices)) {
			element.replaceChildren(
				...optionElements(choices, () => section.ownerDocument.createElement("option")),
			);
		}
		if (element.value !== value) {
			element.value = value;
		}
	};

	return (view: ReviewView) => {
		const noTeams = view.teams.every(({ value }) => value === "");
		section.hidden = !view.visible;
		controls.noTeams.hidden = !noTeams;
		setHidden(controls.back, !view.checkAgain);
		if (view.checkAgain && controls.form.contains(root.activeElement)) {
			// The loading message clears after the first read. Back remains available throughout.
			controls.back.focus();
		}
		controls.form.hidden = noTeams || view.checkAgain;
		select(controls.team, view.teams, view.team);
		select(controls.target, view.targets, view.target);
		controls.destination.textContent = view.destination;
		controls.team.disabled = view.locked;
		controls.target.disabled = view.locked;
		// With nothing to choose, the field and its label say nothing: new work is the only choice.
		controls.targetField.hidden = view.targets.length === 1;
		controls.submit.toggleAttribute("disabled", !view.canSubmit);
		if (message.textContent !== view.message) {
			message.textContent = view.message;
		}
		setHidden(controls.retry, !view.retry);
		setHidden(controls.latest, !view.latest || view.checkAgain);
		setHidden(controls.checkAgain, !view.checkAgain);
		if (controls.announcement.textContent !== view.announcement) {
			controls.announcement.textContent = view.announcement;
		}
		controls.result.hidden = view.result.length === 0;
		if (changed("result", view.result)) {
			controls.result.replaceChildren();
			let card: HTMLElement | undefined;
			const parts = textElements(view.result, (tag, tone) => {
				const part = root.createElement(tag);
				if (tone !== undefined) {
					part.dataset.tone = tone;
				}
				return part;
			});
			for (const [index, part] of parts.entries()) {
				if (part.tagName === "H3") {
					card = section.ownerDocument.createElement("article");
					controls.result.append(card);
				}
				if (part.tagName === "FOOTER") {
					card = undefined;
				}
				(card ?? controls.result).append(part);
				const line = view.result[index];
				if (line?.tag === "button") {
					const status = root.createElement("small");
					status.setAttribute("role", "status");
					part.after(status);
					part.addEventListener("click", () => {
						if (part.ariaBusy === "true") {
							return;
						}
						part.ariaBusy = "true";
						status.textContent = "Finding cited elements…";
						show(line.nodes, (result) => {
							status.textContent = showStatus[result];
							part.ariaBusy = "false";
						});
					});
				}
			}
		}
	};
}
