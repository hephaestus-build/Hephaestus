import { keepFocus } from "@ui-sdk/core";

/** Attach to the destination of a step or link that arrives after navigation.
 * A slow response must leave focus alone if the reader has moved elsewhere. */
export function focusOnArrival(element: HTMLElement | null) {
	if (element) {
		keepFocus(() => (element.isConnected ? element : undefined));
	}
}
