import { createFocusRecovery } from "@ui-sdk/core";
import { type RefCallback, type RefObject, useId, useState } from "react";

type FocusTarget =
	| string
	| RefObject<HTMLElement | null>
	| ((from: HTMLElement) => HTMLElement | null);

const recovery = createFocusRecovery<FocusTarget>({
	fallback: ({ el, props: target }) => {
		if (typeof target === "string") {
			return document.getElementById(target);
		}
		// UI SDK preserves the scroll position. A heading above a long form can be off screen.
		const destination = typeof target === "function" ? target(el) : target.current;
		if (destination?.isConnected !== true) {
			return null;
		}
		destination.scrollIntoView({ block: "nearest" });
		return destination;
	},
});

/**
 * Bind the control that can disappear while it has focus. UI SDK resolves its replacement
 * after React commits, unless focus has moved elsewhere. Use an id when the destination
 * remounts in the same commit, such as the main region on sign-in. Use a ref to bring an
 * existing control or heading into view. Pass a resolver for a target in the same page region.
 *
 * The target must stay stable. Rebinding while the control has focus looks like removal.
 */
export function useFocusOnLeave(target: FocusTarget): RefCallback<HTMLElement> {
	const key = useId();
	const [ref] = useState(
		() => (element: HTMLElement | null) =>
			element === null ? undefined : recovery.bind(element, { key, props: target }),
	);
	return ref;
}
