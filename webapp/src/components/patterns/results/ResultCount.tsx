import { formatNumber } from "@/lib/numbers";

export interface ResultCountProps {
	total: number | undefined;
	/** Singular and plural, in that order: `["result", "results"]`. */
	noun: readonly [string, string];
	hasFilter?: boolean;
}

/**
 * One sentence on how many rows are below, and whether that is the whole set or what the filters left.
 *
 * **Use it** under a `FilterToolbar`, so a reader knows that a filter is active and how much it hides.
 * **Not for** a list with no rows: use `EmptyState` with an action that clears the filters.
 *
 * While `total` is undefined, it renders nothing. The verb and the noun agree with the count. The
 * sentence is announced when the count changes.
 */
export function ResultCount({ total, noun, hasFilter = false }: ResultCountProps) {
	if (total === undefined) {
		return null;
	}
	const one = total === 1;
	let suffix = "";
	if (hasFilter) {
		suffix = one ? " matches your filters" : " match your filters";
	}
	const text = `${formatNumber(total)} ${one ? noun[0] : noun[1]}${suffix}.`;
	return (
		<p role="status" aria-live="polite" className="text-sm text-muted-foreground">
			{text}
		</p>
	);
}
