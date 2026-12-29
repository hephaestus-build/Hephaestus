/** What `review.ts` has besides `@hephaestus/workflow`. */
import type { Result } from "./result.ts";
import { runtime } from "./runtime.ts";

/**
 * Stores results now, so a later stop does not lose them. All results of a practice come in one call, which ends the
 * practice. Results that `review.ts` returns are saved in the same way.
 */
export const save = async (results: readonly Result[]): Promise<void> => runtime().save(results);
