import { createFocusRecovery } from "@ui-sdk/core";
import { useState } from "react";

/** Where a level's action was, read when it mounts, since it is gone when focus needs it. */
interface ActionPlace {
	actions: HTMLElement | null;
	body: HTMLElement | null;
}

/** The first action still beside the one that left, or else the level's body. */
function nextInLevel({ actions, body }: ActionPlace): HTMLElement | null {
	// The row of actions can leave with its last one, as a review that stopped leaves nothing to do.
	const action =
		actions?.isConnected === true
			? actions.querySelector<HTMLElement>("button:not(:disabled), a[href]")
			: null;
	return action ?? body;
}

const recovery = createFocusRecovery<ActionPlace>({ fallback: ({ props }) => nextInLevel(props) });

/**
 * Keeps focus in a drawer level when a decision replaces the action that has it, such as Cancel
 * review, which becomes Request another review once the review stops. Focus goes to the level's
 * first remaining action, or else to its body, and not to the page: a keyboard or screen reader user
 * stays in the level they were working in.
 *
 * The actions stand in the footer of the drawer, or in an element with `data-slot="level-actions"`.
 *
 * `actionRef` goes on the action. `finalFocus` goes on the content of a dialog the action opens: UI SDK
 * returns focus to the action, but when the action and the open dialog leave together, it has
 * nothing of the level to return to.
 */
export function useLevelActionFocus() {
	const [focus] = useState(() => {
		let action: HTMLElement | null = null;
		let place: ActionPlace = { actions: null, body: null };
		return {
			actionRef: (element: HTMLElement | null) => {
				if (element === null) {
					return;
				}
				action = element;
				const level = element.closest('[data-slot="drawer-content"]');
				place = {
					actions: element.closest<HTMLElement>(
						'[data-slot="drawer-footer"], [data-slot="level-actions"]',
					),
					body: level?.querySelector<HTMLElement>('[data-slot="drawer-body"]') ?? null,
				};
				return recovery.bind(element, { key: "level-action", props: place });
			},
			finalFocus: () => (action?.isConnected === true ? action : nextInLevel(place)),
		};
	});
	return focus;
}
