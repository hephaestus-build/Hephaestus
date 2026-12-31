import { z } from "zod";

import { choices } from "@/areas/work/work-address";

/** The filters that only Outline's documents have, by the names that the address and the read share. */
export const outlineFilterSchema = z.object({
	/** The ids of collections. */
	collection: choices,
	/** Whether a document has an unresolved comment. */
	unresolved: z.boolean().optional().catch(undefined),
	/** A UTC day. The documents without an edit since then. */
	quietSince: z.iso.date().optional().catch(undefined),
});

export type OutlineFilter = z.infer<typeof outlineFilterSchema>;

export const NO_OUTLINE_FILTER = {
	collection: undefined,
	unresolved: undefined,
	quietSince: undefined,
} satisfies OutlineFilter;

/** Whether the filter names how documents are now. The days of the page then narrow nothing. */
export function isCurrent({ unresolved, quietSince }: OutlineFilter) {
	return unresolved !== undefined || quietSince !== undefined;
}

/** The filter that the `query` of a number names, so that its link lists exactly what it counts. */
export function outlineFilterOf(query: string): OutlineFilter {
	const values = new URLSearchParams(query);
	const unresolved = values.get("unresolved");
	return outlineFilterSchema.parse({
		collection: values.getAll("collection"),
		unresolved: unresolved === null ? undefined : unresolved === "true",
		quietSince: values.get("quietSince") ?? undefined,
	});
}
