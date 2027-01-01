import type { CursorPageDtoWorkItemRow } from "@/api/types.gen";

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

export function attentionOf(
	pages: Record<AttentionPart, CursorPageDtoWorkItemRow>,
): WorkAttentionData {
	const own = new Set(pages.reviews.content.map(({ id }) => id));
	return {
		items: [
			// The query says that a review is asked, also where the time of the request is not known.
			...pages.reviews.content.map((row) => ({ ...itemOfRow(row), reason: "requests" as const })),
			// Work can ask the reader by name and through a team. It waits once.
			...pages.teamReviews.content
				.filter(({ id }) => !own.has(id))
				.map((row) => ({ ...itemOfRow(row), reason: "requests" as const })),
			...pages.returned.content.map((row) => ({
				...itemOfRow(row),
				reason: row.status === "failed" ? ("failed" as const) : ("changes" as const),
			})),
			...pages.approved.content.map((row) => ({ ...itemOfRow(row), reason: "approved" as const })),
		],
		more: (["reviews", "teamReviews", "returned", "approved"] as const).filter(
			(part) => pages[part].nextCursor !== undefined,
		),
	};
}
