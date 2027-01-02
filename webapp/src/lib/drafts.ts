import { useSyncExternalStore } from "react";

/**
 * Unsent text per text field, for this tab: leaving the field and coming back restores what the
 * person was writing there. Memory only; a reload starts empty.
 */
const drafts = new Map<string, string>();
const listeners = new Set<() => void>();

function subscribe(onChange: () => void) {
	listeners.add(onChange);
	return () => {
		listeners.delete(onChange);
	};
}

const emptyDraft = () => "";
const ignoreChanges = () => () => undefined;

export function useDraft(key?: string): string {
	return useSyncExternalStore(
		key === undefined ? ignoreChanges : subscribe,
		key === undefined ? emptyDraft : () => readDraft(key),
		emptyDraft,
	);
}

export function useHasDraft(key: string): boolean {
	return useSyncExternalStore(
		subscribe,
		() => drafts.has(key),
		() => false,
	);
}

export function readDraft(key: string): string {
	return drafts.get(key) ?? "";
}

export function writeDraft(key: string, text: string) {
	if (text === readDraft(key)) {
		return;
	}
	if (text === "") {
		drafts.delete(key);
	} else {
		drafts.set(key, text);
	}
	for (const listener of listeners) {
		listener();
	}
}

/** Resets the tab's draft memory between tests. */
export function clearDrafts() {
	drafts.clear();
}
