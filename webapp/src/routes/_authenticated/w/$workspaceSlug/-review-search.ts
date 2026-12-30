import { z } from "zod";

/** The open run, check, step or part of a review, as the address holds it. */
export const reviewPlaceSearch = z.object({
	/** The open workflow run, check or step. */
	step: z.string().optional(),
	/** The open part of the reviewed work. */
	part: z.string().optional(),
});
export type ReviewPlace = z.infer<typeof reviewPlaceSearch>;

export const reviewSearch = reviewPlaceSearch.extend({
	view: z.literal("workspace").optional(),
});
