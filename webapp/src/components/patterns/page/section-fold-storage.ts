const STORAGE_PREFIX = "hephaestus:section-folded:";

/**
 * The reader's stored choice: folded, opened, or none yet. Storage can be unavailable or full; the
 * section then starts in its default and forgets the choice.
 */
function readFolded(key: string): boolean | undefined {
	try {
		const stored = window.localStorage.getItem(STORAGE_PREFIX + key);
		return stored === null ? undefined : stored === "true";
	} catch {
		return undefined;
	}
}

export function storeFolded(key: string, folded: boolean) {
	try {
		window.localStorage.setItem(STORAGE_PREFIX + key, String(folded));
	} catch {
		// The choice lasts until the page closes.
	}
}

export function sectionIsOpen(key: string | undefined, defaultOpen = true): boolean {
	if (key === undefined) {
		return true;
	}
	const folded = readFolded(key);
	return folded === undefined ? defaultOpen : !folded;
}

/** Forgets one stored choice. A story or test starts from it, so none inherits another's fold. */
export function forgetSectionFold(key: string) {
	try {
		window.localStorage.removeItem(STORAGE_PREFIX + key);
	} catch {
		// Nothing was stored.
	}
}
