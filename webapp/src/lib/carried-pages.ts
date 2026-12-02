import { useSyncExternalStore } from "react";

/**
 * The questions sent in this tab that carried the page they were asked on, by request id, with the
 * page's name (ADR 0170 decision 6). The server does not know yet: the model side adds the page
 * snapshot to the question and stores a note in its place, and then the stored turn says it.
 */
let carried: ReadonlyMap<string, string> = new Map();

const listeners = new Set<() => void>();

function subscribe(listener: () => void) {
	listeners.add(listener);
	return () => {
		listeners.delete(listener);
	};
}

/** Records that the question sent with `requestId` carried the page named `pageName`. */
export function rememberCarriedPage(requestId: string, pageName: string) {
	carried = new Map([...carried, [requestId, pageName]]);
	for (const listener of listeners) {
		listener();
	}
}

export function useCarriedPages(): ReadonlyMap<string, string> {
	return useSyncExternalStore(subscribe, () => carried);
}
