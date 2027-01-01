/** What `review.ts` has besides `@hephaestus/workflow`. */
import type { ReviewCheck } from "./review-check.ts";
import { runtime } from "./runtime.ts";

/**
 * Stores checks now, so a later stop does not lose them. All checks of a practice come in one call, which ends the
 * practice. Results that `review.ts` returns are saved in the same way.
 */
export const save = async (reviewChecks: readonly ReviewCheck[]): Promise<void> =>
	runtime().save(reviewChecks);
