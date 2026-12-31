import type { FacetStatus } from "@/components/patterns/results/FacetMultiSelect";

/** The state of a filter whose choices load as it opens. `noun` is the plural of what it lists. */
export function facetStatus(
	{ isError, isPending }: { isError: boolean; isPending: boolean },
	noun: string,
): FacetStatus {
	if (isError) {
		return {
			status: "error",
			failure: `We could not load ${noun}. Close the list and try again.`,
		};
	}
	return { status: isPending ? "loading" : "ready" };
}
