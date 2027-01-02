import type { QueryStatus } from "@tanstack/react-query";

import type { FacetStatus } from "@/components/patterns/results/FacetMultiSelect";

/** What Work gives a filter by a noun of one tool, such as its repositories. */
export interface ToolFilterProps {
	workspaceSlug: string;
	/** The ids of the tool that the address names. */
	selected?: readonly string[];
	onChange: (choices: string[] | undefined) => void;
}

/** The state of a filter whose choices load as it opens. `noun` is the plural of what it lists. */
export function facetStatus(read: QueryStatus, noun: string): FacetStatus {
	if (read === "error") {
		return {
			status: "error",
			failure: `We could not load ${noun}. Close the list and try again.`,
		};
	}
	return { status: read === "pending" ? "loading" : "ready" };
}
