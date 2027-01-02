import type { CursorPageDtoWorkItemRow, WorkItemRow } from "@/api/types.gen";
import type { WorkReason } from "@/domain/integrations/contract/define-integration";

import type { WorkQuery } from "./work-address";
import type { WorkFilters } from "./work-question";
import type { WorkItem } from "./work-reads";
import { itemOfRow } from "./work-rows";

/** What waits for the reader: reviews that are asked of them or of their teams, and their own work that came back or is approved. */
export const ATTENTION = {
	reviews: { person: ["me"], role: "reviewer", status: ["review"] },
	teamReviews: { person: ["me"], role: "team-reviewer", status: ["review"] },
	returned: { person: ["me"], role: "author", status: ["changes", "failed"] },
	approved: { person: ["me"], role: "author", status: ["merge"] },
} satisfies Record<string, WorkFilters & WorkQuery>;

export type AttentionPart = keyof typeof ATTENTION;

export interface WorkAttentionData {
	/** The reviews first, those of the reader before those of their teams, then the reader's own work, each in the order of the server. */
	items: readonly WorkItem[];
	/** The parts that have more work than the list holds. */
	more: readonly AttentionPart[];
}

/**
 * Work waits once, in the first part that has it: it can ask the reader by name and through a team, and its status can
 * change between the reads of two parts.
 */
export function attentionOf(
	pages: Record<AttentionPart, CursorPageDtoWorkItemRow>,
): WorkAttentionData {
	const items = new Map<string, WorkItem>();
	const add = (part: AttentionPart, reasonOf: (row: WorkItemRow) => WorkReason) => {
		for (const row of pages[part].content) {
			if (!items.has(row.id)) {
				items.set(row.id, { ...itemOfRow(row), reason: reasonOf(row) });
			}
		}
	};
	// The query says that a review is asked, also where the time of the request is not known.
	add("reviews", () => "requests");
	add("teamReviews", () => "requests");
	add("returned", ({ status }) => (status === "failed" ? "failed" : "changes"));
	add("approved", () => "approved");
	return {
		items: [...items.values()],
		more: (["reviews", "teamReviews", "returned", "approved"] as const).filter(
			(part) => pages[part].nextCursor !== undefined,
		),
	};
}
