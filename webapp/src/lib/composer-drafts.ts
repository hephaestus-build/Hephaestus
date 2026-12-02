import { useSyncExternalStore } from "react";

import { type ConversationPlace, placeId } from "@/lib/conversation-place";

/**
 * Unsent text per composer, for this tab: switching to another thread and back restores what the
 * developer was writing there. Memory only; a reload starts empty.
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

/** The draft of a place's main conversation, which its page and the Hephaestus panel share. */
export function mainConversationDraftKey(place: ConversationPlace): string {
	return `${placeId(place)}:main`;
}

/**
 * Puts a question into the main conversation's draft, after any words already there, so nothing the
 * developer typed is lost. It sends nothing: the developer reads the draft and sends it.
 */
export function prefillConversationDraft(place: ConversationPlace, text: string) {
	const key = mainConversationDraftKey(place);
	const kept = readDraft(key).trimEnd();
	writeDraft(key, kept === "" ? text : `${kept}\n\n${text}`);
}

/** Resets the tab's draft memory between tests. */
export function clearDrafts() {
	drafts.clear();
}
