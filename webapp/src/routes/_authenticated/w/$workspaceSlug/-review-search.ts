import { z } from "zod";

import { reviewSearch } from "./-detail-address";

/** The open run, check or step of a review, as the address holds it. */
export const reviewPlaceSearch = z.object({
	/** The open workflow run, check or step. */
	step: z.string().optional(),
});
export type ReviewPlace = z.infer<typeof reviewPlaceSearch>;

/** The address of the review page: whose view it is, and the open place. */
export const reviewPageSearch = reviewSearch.extend(reviewPlaceSearch.shape);
