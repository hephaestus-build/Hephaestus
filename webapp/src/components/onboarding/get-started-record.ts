import { useSyncExternalStore } from "react";

/**
 * Whether the reader hid Get started, in this browser, for one account and workspace. It decides
 * only whether the offer shows, never what is true: each row's status comes from the server. The
 * Get started page shows the offer again.
 */
export type GetStartedRecord = "hidden";

/**
 * One record per account and workspace, so a second person on a shared browser starts from their
 * own. A lost record shows the offer again on a new device, only while a setup step is open, and
 * the offer interrupts nothing. A server record would need a column, an export entry and an erasure
 * entry for that.
 */
export const getStartedRecordKey = (accountId: string, workspaceSlug: string) =>
	`hephaestus:get-started:${accountId}:${workspaceSlug}`;

/** Records that storage refused, kept until the page closes. */
const unsaved = new Map<string, GetStartedRecord | undefined>();
const listeners = new Set<() => void>();

function subscribe(listener: () => void): () => void {
	listeners.add(listener);
	// Another tab of this browser can hide or show it too.
	window.addEventListener("storage", listener);
	return () => {
		listeners.delete(listener);
		window.removeEventListener("storage", listener);
	};
}

function readRecord(key: string): GetStartedRecord | undefined {
	if (unsaved.has(key)) {
		return unsaved.get(key);
	}
	try {
		return window.localStorage.getItem(key) === "hidden" ? "hidden" : undefined;
	} catch {
		return undefined;
	}
}

/** Keeps the record, or removes it, and tells every reader of it. */
export function writeGetStartedRecord(
	accountId: string,
	workspaceSlug: string,
	record: GetStartedRecord | undefined,
) {
	const key = getStartedRecordKey(accountId, workspaceSlug);
	try {
		if (record === undefined) {
			window.localStorage.removeItem(key);
		} else {
			window.localStorage.setItem(key, record);
		}
		unsaved.delete(key);
	} catch {
		unsaved.set(key, record);
	}
	for (const listener of listeners) {
		listener();
	}
}

/** The reader's record for this workspace; nothing without an account. */
export function useGetStartedRecord(
	accountId: string | undefined,
	workspaceSlug: string | undefined,
): GetStartedRecord | undefined {
	const key =
		accountId === undefined || workspaceSlug === undefined
			? undefined
			: getStartedRecordKey(accountId, workspaceSlug);
	return useSyncExternalStore(
		subscribe,
		() => (key === undefined ? undefined : readRecord(key)),
		() => undefined,
	);
}
