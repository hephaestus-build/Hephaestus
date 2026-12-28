export const BASELINE_DIRECTORY = "server/application/src/test/resources/architecture";
/** Unexplained entries may only shrink. Other lists have their own approval rules. */
export const DEBT_MARKER = "# debt: shrink-only";

export function isDebt(source: string) {
	return source.split("\n", 1)[0]?.trim() === DEBT_MARKER;
}

/** Lists that no reason can extend. An entry leaves when its cause is gone, and nothing takes its place. */
export function isFrozen(name: string) {
	return name === "moved-mentor-packages.txt" || name === "foreign-uses.txt";
}

// LegacyBoundaryBaseline separates a reason with " |". A field name can contain a literal #.
export function storeEntry(raw: string) {
	const line = raw.trim();
	if (line === "" || line.startsWith("#")) {
		return;
	}
	const separator = line.indexOf(" |");
	const entry = separator === -1 ? line : line.slice(0, separator).trimEnd();
	const reason = separator === -1 ? "" : line.slice(separator + 2).trim();
	// A base from before the lists lost their counts can still end an entry with one, such as ` x5`.
	return { key: entry.replace(/ x\d+$/u, ""), reason };
}
