import { z } from "zod";
import {
	REVIEW_SECTION_IDS,
	type ReviewSectionId,
} from "@/modules/reviews/requests/review-settings-address";

export const REVIEW_SECTIONS = [
	{
		id: "automated-review",
		label: "Automated review",
		description:
			"Choose the review model, what starts a review, which work Hephaestus may review, and how often to keep checking.",
	},
	{
		id: "past-work",
		label: "Past work",
		description:
			"Catch up on work that was already there before reviews were turned on. You get an estimate first, then decide whether to run it.",
	},
] as const satisfies readonly { id: ReviewSectionId; label: string; description: string }[];

/**
 * `catch` rather than a hard failure: a stale bookmark naming a section that no longer exists should
 * open the page, not a router error.
 */
export const reviewSearchSchema = z.object({
	section: z.enum(REVIEW_SECTION_IDS).optional().catch(undefined),
});
