import { createFocusRecovery } from "@ui-sdk/core";
import { useState } from "react";

/** Where a level's action was, read when it mounts, since it is gone when focus needs it. */
interface ActionPlace {
	footer: HTMLElement | null;
	body: HTMLElement | null;
}

/** The level's first action still in its footer, or else the level's body. */
function nextInLevel({ footer, body }: ActionPlace): HTMLElement | null {
	// The footer can leave with its last action, as a review that stopped leaves nothing to do.
	const action =
		footer?.isConnected === true
			? footer.querySelector<HTMLElement>("button:not(:disabled), a[href]")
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
 * `actionRef` goes on the action. `finalFocus` goes on the content of a dialog the action opens: UI SDK
 * returns focus to the action, but when the action and the open dialog leave together, it has
 * nothing of the level to return to.
 */
export function useLevelActionFocus() {
	const [focus] = useState(() => {
		let action: HTMLElement | null = null;
		let place: ActionPlace = { footer: null, body: null };
		return {
			actionRef: (element: HTMLElement | null) => {
				if (element === null) {
					return;
				}
				action = element;
				const level = element.closest('[data-slot="drawer-content"]');
				place = {
					footer: element.closest<HTMLElement>('[data-slot="drawer-footer"]'),
					body: level?.querySelector<HTMLElement>('[data-slot="drawer-body"]') ?? null,
				};
				return recovery.bind(element, { key: "level-action", props: place });
			},
			finalFocus: () => (action?.isConnected === true ? action : nextInLevel(place)),
		};
	});
	return focus;
}
