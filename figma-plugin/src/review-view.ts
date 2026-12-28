import type { ShowResult } from "./messages.ts";
import type { PreviewRow } from "./preview.ts";
import type { Choice, Line, ReviewCard, ReviewView } from "./review-flow.ts";

/** What the panel says about the relaunch button on the reviewed item. */
export const relaunchText = {
	added:
		"The work you reviewed now has a Review with Hephaestus button. Select it to see the button.",
	notAdded: "Figma did not let Hephaestus add the review button to the work you reviewed.",
	notRemoved: "Figma did not let Hephaestus remove the button from the selected work.",
	notRemovedSelection:
		"Select one section, frame or table that has the review button, then remove it.",
} as const;

// Mirror only badgeVariant from outcome-defs.ts and severity-defs.ts in webapp/src/components/practice-vocabulary/.
// The open codes belong to separate vocabularies. A new severity can share an outcome's name.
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

interface ReviewActions {
	show: (nodes: string[], report: ReportShow) => void;
	/** The member opened or closed an earlier review. */
	showReview: (reviewId: string, open: boolean) => void;
	choosePractice: (value: string, checked: boolean) => void;
}

/**
 * Draws the flow's view. A part that did not change is not touched, so a refresh of the reviews keeps focus, an open
 * list and the reading position where they were.
 */
export function reviewRenderer(root: Document, actions: ReviewActions) {
	// A live iframe has its own element constructors. DOMParser documents use the caller's.
	const dom = root.defaultView ?? window;
	const controls = {
		section: byId("review", dom.HTMLElement, root),
		noWorkspaces: byId("review-no-workspaces", dom.HTMLParagraphElement, root),
		form: byId("review-form", dom.HTMLElement, root),
		workspaceField: byId("review-workspace-field", dom.HTMLLabelElement, root),
		workspace: byId("review-workspace", dom.HTMLSelectElement, root),
		practices: byId("review-practices", dom.HTMLFieldSetElement, root),
		practiceList: byId("review-practice-list", dom.HTMLElement, root),
		submit: byId("review-submit", dom.HTMLElement, root),
		message: byId("review-message", dom.HTMLParagraphElement, root),
		retry: byId("review-retry", dom.HTMLButtonElement, root),
		checkAgain: byId("review-check", dom.HTMLButtonElement, root),
		announcement: byId("review-announcement", dom.HTMLParagraphElement, root),
		reviews: byId("reviews", dom.HTMLElement, root),
		list: byId("review-list", dom.HTMLElement, root),
		remove: byId("review-delete", dom.HTMLButtonElement, root),
		removeQuestion: byId("review-delete-question", dom.HTMLElement, root),
		fresh: byId("review-fresh", dom.HTMLButtonElement, root),
		freshQuestion: byId("review-fresh-question", dom.HTMLElement, root),
		copy: byId("review-copy", dom.HTMLElement, root),
		copyText: byId("review-copy-text", dom.HTMLElement, root),
	};
	const { message, list } = controls;
	const drawn = new Map<string, string>();
	const cards = new Map<string, HTMLElement>();
	const changed = (part: string, value: unknown) => {
		const next = JSON.stringify(value);
		if (drawn.get(part) === next) {
			return false;
		}
		drawn.set(part, next);
		return true;
	};
	const setHidden = (part: HTMLElement, hidden: boolean) => {
		if (hidden && part.contains(root.activeElement)) {
			message.focus();
		}
		part.hidden = hidden;
	};

	function drawLines(lines: readonly Line[]): HTMLElement[] {
		return textElements(lines, (tag, tone) => {
			const part = root.createElement(tag);
			if (tone !== undefined) {
				part.dataset.tone = tone;
			}
			return part;
		}).flatMap((part, index) => {
			const line = lines[index];
			if (line?.tag !== "button") {
				return [part];
			}
			const status = root.createElement("small");
			status.setAttribute("role", "status");
			part.addEventListener("click", () => {
				if (part.ariaBusy === "true") {
					return;
				}
				part.ariaBusy = "true";
				status.textContent = "Finding cited elements…";
				actions.show(line.nodes, (result) => {
					status.textContent = showStatus[result];
					part.ariaBusy = "false";
				});
			});
			return [part, status];
		});
	}

	function drawObservations(lines: readonly Line[], open: boolean) {
		const details = root.createElement("details");
		details.className = "observations";
		details.open = open;
		const summary = root.createElement("summary");
		summary.textContent = "Observations";
		details.append(summary);
		let card: HTMLElement = details;
		for (const part of drawLines(lines)) {
			if (part.tagName === "H3") {
				card = root.createElement("article");
				details.append(card);
			}
			card.append(part);
		}
		return details;
	}

	function drawCard(review: ReviewCard, newest: boolean, before: HTMLElement | undefined) {
		const parts = drawLines(review.lines);
		if (review.observations.length > 0) {
			const open = before?.querySelector<HTMLDetailsElement>("details.observations")?.open === true;
			parts.push(drawObservations(review.observations, open));
		}
		if (newest) {
			const card = root.createElement("article");
			const time = root.createElement("small");
			time.textContent = review.time;
			card.append(time, ...parts);
			return card;
		}
		const card = root.createElement("details");
		card.className = "earlier";
		card.open = review.open;
		const summary = root.createElement("summary");
		summary.textContent = review.time;
		card.append(summary, ...parts);
		card.addEventListener("toggle", () => actions.showReview(review.reviewId, card.open));
		return card;
	}

	function drawReviews(reviews: readonly ReviewCard[]) {
		for (const [index, review] of reviews.entries()) {
			const { reviewId } = review;
			if (changed(`review:${reviewId}`, [review, index === 0])) {
				const before = cards.get(reviewId);
				const card = drawCard(review, index === 0, before);
				cards.set(reviewId, card);
				before?.replaceWith(card);
			}
		}
		const ids = reviews.map(({ reviewId }) => reviewId);
		if (changed("reviews", ids)) {
			for (const reviewId of cards.keys()) {
				if (!ids.includes(reviewId)) {
					cards.delete(reviewId);
					drawn.delete(`review:${reviewId}`);
				}
			}
			list.replaceChildren(...cardsOf(ids));
		}
	}

	function cardsOf(ids: readonly string[]) {
		return ids.flatMap((reviewId) => cards.get(reviewId) ?? []);
	}

	function drawPractices({ practices, locked }: ReviewView) {
		controls.practices.hidden = practices.length === 0;
		controls.practices.disabled = locked;
		if (
			changed(
				"practices",
				practices.map(({ value, label }) => [value, label]),
			)
		) {
			controls.practiceList.replaceChildren(
				...practices.map(({ value, label }) => {
					const wrapper = root.createElement("label");
					const input = root.createElement("input");
					input.type = "checkbox";
					input.value = value;
					input.addEventListener("change", () => actions.choosePractice(value, input.checked));
					wrapper.append(input, " ", label);
					return wrapper;
				}),
			);
		}
		for (const [index, input] of controls.practiceList.querySelectorAll("input").entries()) {
			input.checked = practices[index]?.checked === true;
		}
	}

	return (view: ReviewView) => {
		const none = view.workspaces.every(({ value }) => value === "");
		controls.section.hidden = !view.visible;
		controls.noWorkspaces.hidden = !none;
		setHidden(controls.form, none || !view.form);
		if (changed("workspaces", view.workspaces)) {
			controls.workspace.replaceChildren(
				...optionElements(view.workspaces, () => root.createElement("option")),
			);
		}
		if (controls.workspace.value !== view.workspace) {
			controls.workspace.value = view.workspace;
		}
		controls.workspace.disabled = view.locked;
		// With one workspace there is nothing to choose.
		controls.workspaceField.hidden = none || view.workspaces.length === 1;
		drawPractices(view);
		controls.submit.toggleAttribute("disabled", !view.canSubmit);
		if (message.textContent !== view.message) {
			message.textContent = view.message;
		}
		setHidden(controls.retry, !view.retry);
		setHidden(controls.checkAgain, !view.checkAgain);
		if (controls.announcement.textContent !== view.announcement) {
			controls.announcement.textContent = view.announcement;
		}
		controls.reviews.hidden = view.reviews.length === 0;
		drawReviews(view.reviews);
		setHidden(controls.remove, view.deletion !== "offered");
		setHidden(controls.removeQuestion, view.deletion !== "asked");
		setHidden(controls.fresh, view.fresh !== "offered");
		setHidden(controls.freshQuestion, view.fresh !== "asked");
		if (view.copyOf !== undefined) {
			controls.copyText.textContent = `Is this a copy of “${view.copyOf}”?`;
		}
		setHidden(controls.copy, view.copyOf === undefined);
	};
}
