import { reviewPlaceSearch } from "@/areas/reviews/runs/live-review/review-place";

import { reviewSearch } from "./-detail-address";

/** The address of the review page: whose view it is, and the open place. */
export const reviewPageSearch = reviewSearch.extend(reviewPlaceSearch.shape);
