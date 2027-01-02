import type { RegisteredRouter, RouteById } from "@tanstack/react-router";

import type { StatusDef } from "@/components/patterns/status/status-def";

/** The filters that the address of one list of Reviews takes. */
type ListSearch<TList extends "/" | "/checks" | "/problems" | "/feedback"> = Partial<
	RouteById<
		RegisteredRouter["routeTree"],
		`/_authenticated/w/$workspaceSlug/admin/practices/reviews${TList}`
	>["types"]["searchSchema"]
>;

/** A list tab, filtered: where a count opens. */
export type ReviewListTarget =
	| { list: "reviews"; search: ListSearch<"/"> }
	| { list: "checks"; search: ListSearch<"/checks"> }
	| { list: "problems"; search: ListSearch<"/problems"> }
	| { list: "feedback"; search: ListSearch<"/feedback"> };

/**
 * One count, in the words, icon and colour of the registry that owns its value, and the list
 * filtered to exactly the rows it counts: the server counts by the same predicate the list filters on.
 */
export interface OutcomeSlot {
	key: string;
	def: StatusDef;
	label: string;
	count: number;
	/** How many figures the server withheld from `count`, which is then a lower bound. */
	missing?: number;
	target?: ReviewListTarget;
}

/**
 * The days a count covers, as the lists' `from`/`to` params, and the practice it is about. A count
 * built without one names no list, and reads as words only.
 */
export interface OutcomeScope {
	from?: string;
	to?: string;
	practiceSlug?: string;
}

export function scopeSearch(scope: OutcomeScope): {
	from?: string;
	to?: string;
	practiceSlug?: string[];
} {
	return {
		from: scope.from,
		to: scope.to,
		practiceSlug: scope.practiceSlug === undefined ? undefined : [scope.practiceSlug],
	};
}

export interface AttentionGroup<TState> {
	state: TState;
	/** Every row the group counts. */
	list: ReviewListTarget;
	/**
	 * What the count is out of over the same window: the reviews that finished, or the feedback that
	 * was sent. Absent while it loads, when the count stands alone.
	 */
	of?: number;
}

/** A range by name, as a sentence leads with it and ends with it: "Last 30 days", "in the last 30 days". */
export interface AttentionRange {
	label: string;
	during: string;
}
