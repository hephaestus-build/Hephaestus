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

export interface ReviewControls {
	section: HTMLElement;
	noTeams: HTMLElement;
	form: HTMLElement;
	team: HTMLSelectElement;
	target: HTMLSelectElement;
	destination: HTMLElement;
	submit: HTMLButtonElement;
	/** The live region. It takes focus when the control that had it goes away. */
	message: HTMLElement;
	retry: HTMLButtonElement;
	latest: HTMLButtonElement;
	checkAgain: HTMLButtonElement;
	/** A second live region, so a change of the review does not read the whole result again. */
	announcement: HTMLElement;
	result: HTMLElement;
}

/**
 * Draws the flow's view. A part that did not change is not touched, so a refresh of the review keeps focus, an open
 * list and the reading position where they were.
 */
export function reviewRenderer(controls: ReviewControls) {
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
		controls.form.hidden = noTeams;
		select(controls.team, view.teams, view.team);
		select(controls.target, view.targets, view.target);
		controls.destination.textContent = view.destination;
		controls.team.disabled = view.locked;
		controls.target.disabled = view.locked;
		// Not `disabled`, which takes the focus from a keyboard user at each submission. The flow refuses the click.
		controls.submit.ariaDisabled = String(!view.canSubmit);
		if (message.textContent !== view.message) {
			message.textContent = view.message;
		}
		setHidden(controls.retry, !view.retry);
		setHidden(controls.latest, !view.latest);
		setHidden(controls.checkAgain, !view.checkAgain);
		if (controls.announcement.textContent !== view.announcement) {
			controls.announcement.textContent = view.announcement;
		}
		controls.result.hidden = view.result.length === 0;
		if (changed("result", view.result)) {
			controls.result.replaceChildren(
				...textElements(view.result, (tag) => section.ownerDocument.createElement(tag)),
			);
		}
	};
}
