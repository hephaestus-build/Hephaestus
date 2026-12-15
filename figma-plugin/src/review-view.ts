import type { Choice, Line, ReviewView } from "./review-flow.ts";

/**
 * The only way server text enters the page: each line is an element that gets `textContent`. The type allows no other
 * property, so HTML in a text stays text.
 */
export function textElements<E extends { textContent: string | null }>(
	lines: readonly Line[],
	create: (tag: Line["tag"]) => E,
): E[] {
	return lines.map(({ tag, text }) => {
		const element = create(tag);
		element.textContent = text;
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

export function showSamples(root: Document, notes: string[]) {
	byId("samples", HTMLElement, root).replaceChildren(
		...notes.slice(0, 3).map((text) => {
			const note = root.createElement("span");
			note.textContent = text;
			return note;
		}),
	);
}

/**
 * Draws the flow's view. A part that did not change is not touched, so a refresh of the review keeps focus, an open
 * list and the reading position where they were.
 */
export function reviewRenderer(root: Document) {
	const controls = {
		section: byId("review", HTMLElement, root),
		noTeams: byId("review-no-teams", HTMLParagraphElement, root),
		form: byId("review-form", HTMLElement, root),
		team: byId("review-team", HTMLSelectElement, root),
		target: byId("review-target", HTMLSelectElement, root),
		destination: byId("review-destination", HTMLParagraphElement, root),
		submit: byId("review-submit", HTMLElement, root),
		back: byId("review-back", HTMLButtonElement, root),
		message: byId("review-message", HTMLParagraphElement, root),
		retry: byId("review-retry", HTMLButtonElement, root),
		latest: byId("review-latest", HTMLButtonElement, root),
		checkAgain: byId("review-check", HTMLButtonElement, root),
		announcement: byId("review-announcement", HTMLParagraphElement, root),
		result: byId("review-result", HTMLElement, root),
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
		controls.form.hidden = noTeams || view.checkAgain;
		setHidden(controls.back, !view.checkAgain);
		select(controls.team, view.teams, view.team);
		select(controls.target, view.targets, view.target);
		controls.destination.textContent = view.destination;
		controls.team.disabled = view.locked;
		controls.target.disabled = view.locked;
		controls.target.hidden = view.targets.length === 1;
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
			for (const part of textElements(view.result, (tag) =>
				section.ownerDocument.createElement(tag),
			)) {
				if (part.tagName === "H3") {
					card = section.ownerDocument.createElement("article");
					controls.result.append(card);
				}
				if (part.tagName === "FOOTER") {
					card = undefined;
				}
				(card ?? controls.result).append(part);
			}
		}
	};
}
