export const BASELINE_DIRECTORY = "server/application/src/test/resources/architecture";
/** Unexplained entries may only shrink. Other lists have their own approval rules. */
export const DEBT_MARKER = "# debt: shrink-only";

export function isDebt(source: string) {
	return source.split("\n", 1)[0]?.trim() === DEBT_MARKER;
}

function isScm(name: string) {
	return name === "private-scm-review-members.txt" || name === "legacy-scm-members.txt";
}

/** Lists that no reason can extend. An entry leaves when its cause is gone, and nothing takes its place. */
export function isFrozen(name: string) {
	return (
		isScm(name) ||
		name.startsWith("moved-") ||
		name === "hidden-types.txt" ||
		name === "published-types.txt"
	);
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
	const suffix = / x(?<count>\d+)$/u.exec(entry);
	const key = suffix === null ? entry : entry.slice(0, suffix.index);
	return { key, count: Number(suffix?.groups?.count ?? 1), reason };
}
