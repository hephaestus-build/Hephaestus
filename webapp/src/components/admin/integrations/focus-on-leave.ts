import { createFocusRecovery } from "@ui-sdk/core";
import type { RefCallback } from "react";

/**
 * Runs its fallback a microtask after the control leaves, once React has finished the commit. So a
 * heading that remounts in the same commit, as a card keyed by its connection does, is found by id.
 */
const recovery = createFocusRecovery<string>({
	fallback: ({ props: targetId }) => document.getElementById(targetId),
});

const refs = new Map<string, RefCallback<HTMLElement>>();

/**
 * A ref for a control that can leave the page while it has focus: a confirmed disconnect or removal
 * takes its own button, its open confirmation, or both. Focus then goes to the element with
 * `targetId`, a heading with `tabIndex={-1}`, and not to the page. A Cancel returns focus to the
 * trigger first, so the control leaves without focus and nothing moves.
 *
 * The ref is the same function for each id. A new ref on each render would unbind the control while
 * it has focus, which reads as the control leaving.
 */
export function focusOnLeave(targetId: string): RefCallback<HTMLElement> {
	let ref = refs.get(targetId);
	if (ref === undefined) {
		ref = (element) =>
			element === null ? undefined : recovery.bind(element, { key: targetId, props: targetId });
		refs.set(targetId, ref);
	}
	return ref;
}
