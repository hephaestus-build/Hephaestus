import { z } from "zod";

/** The open run, check or step of a review, as the address holds it. */
export const reviewPlaceSearch = z.object({
	/** The open workflow run, check or step. */
	step: z.string().optional(),
});
export type ReviewPlace = z.infer<typeof reviewPlaceSearch>;
