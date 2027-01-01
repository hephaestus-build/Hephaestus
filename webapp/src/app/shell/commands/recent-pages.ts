import { useSyncExternalStore } from "react";
import { z } from "zod";

const STORAGE_PREFIX = "hephaestus:recent-pages:";

/** How many pages the palette remembers. */
export const RECENT_PAGES_LIMIT = 5;

/** Stored text is untrusted: another version of the app, or a person, may have written it. */
const storedIds = z.array(z.string().min(1).max(500)).max(RECENT_PAGES_LIMIT);

/**
 * The ids of the pages that the person last opened from the palette, newest first. Kept in this
 * browser per account, so two people who share a browser each see their own. Unavailable or unreadable
 * storage reads as none.
 */
function readStored(accountId: string): string | null {
	try {
		return window.localStorage.getItem(STORAGE_PREFIX + accountId);
	} catch {
		return null;
	}
}

function parse(stored: string | null): string[] {
	if (stored === null) {
		return [];
	}
	try {
		return storedIds.safeParse(JSON.parse(stored)).data ?? [];
	} catch {
		return [];
	}
}

const listeners = new Set<() => void>();

function subscribe(listener: () => void) {
	listeners.add(listener);
	window.addEventListener("storage", listener);
	return () => {
		listeners.delete(listener);
		window.removeEventListener("storage", listener);
	};
}

/** Puts the page first. Without storage, nothing is kept, and the palette shows no recent pages. */
export function recordRecentPage(accountId: string, id: string) {
	const ids = [id, ...parse(readStored(accountId)).filter((kept) => kept !== id)].slice(
		0,
		RECENT_PAGES_LIMIT,
	);
	try {
		window.localStorage.setItem(STORAGE_PREFIX + accountId, JSON.stringify(ids));
	} catch {
		return;
	}
	for (const listener of listeners) {
		listener();
	}
}

/** The ids of the person's recent pages, newest first. None without an account. */
export function useRecentPageIds(accountId: string | undefined): string[] {
	// The snapshot is the stored text, which compares by value; a parsed array would differ each read.
	const stored = useSyncExternalStore(subscribe, () =>
		accountId === undefined ? null : readStored(accountId),
	);
	return parse(stored);
}
