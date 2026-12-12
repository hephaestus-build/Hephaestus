/**
 * The restore that this browser tab last read, so that a tab drops what it cached before a restore.
 *
 * A restore returns the database to an older backup, so every page that a tab holds in its cache
 * can show values that the database no longer has. The server names the last restore by its time.
 * A tab that reads another time than the one it saw before drops its cached reads. Session storage
 * is per tab, and a browser that refuses it, as a private window may, keeps the value in memory
 * for the life of the page.
 */
const KEY = "hephaestus.restore-notice.restored-at";

/** What a tab holds before the server named a restore. */
const NEVER_RESTORED = "none";

let inMemory: string | undefined;

/** Set once a write failed: the stored value can no longer move, so the page's memory decides. */
let memoryOnly = false;

function seen(): string | undefined {
	if (memoryOnly) {
		return inMemory;
	}
	try {
		return sessionStorage.getItem(KEY) ?? undefined;
	} catch {
		return inMemory;
	}
}

/**
 * Records the restore that the server named, or none, and says whether it differs from the one that
 * this tab saw before. The first read in a tab never differs: the tab has cached nothing from before.
 */
export function noteRestore(restoredAt: Date | undefined): { changed: boolean } {
	const current = restoredAt?.toISOString() ?? NEVER_RESTORED;
	const previous = seen();
	inMemory = current;
	try {
		sessionStorage.setItem(KEY, current);
	} catch {
		// Storage refused: the page keeps the value in memory, and decides from it from now on.
		memoryOnly = true;
	}
	return { changed: previous !== undefined && previous !== current };
}
