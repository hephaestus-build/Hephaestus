import { createFocusRecovery } from "@ui-sdk/core";
import { type RefCallback, useState } from "react";

/**
 * Runs its fallback a microtask after the control leaves, once React has finished the commit. So a
 * heading that remounts in the same commit, as a card keyed by its connection does, is found by id.
 */
const recovery = createFocusRecovery<string>({
	fallback: ({ props: targetId }) => document.getElementById(targetId),
});

/**
 * A ref for a control that can leave the page while it has focus: a confirmed request takes its own
 * button, its open confirmation, or both. Focus then goes to the element with `targetId`, such as a
 * heading with `tabIndex={-1}`, and not to the page. A Cancel returns focus to the trigger first, so the
 * control leaves without focus and nothing moves. The root layout also binds its main content, which a
 * step between a sign-in page and the app replaces with one of the same id.
 *
 * The ref is the same function for the component's life, and so is `targetId`. A new ref on a render
 * would unbind the control while it has focus, which reads as the control leaving.
 */
export function useFocusOnLeave(targetId: string): RefCallback<HTMLElement> {
	const [ref] = useState(
		() => (element: HTMLElement | null) =>
			element === null ? undefined : recovery.bind(element, { key: targetId, props: targetId }),
	);
	return ref;
}
