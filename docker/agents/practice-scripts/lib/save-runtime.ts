import type { Result } from "./result.ts";
import type { AgentOptions, Practice } from "./workflow.ts";

export interface ReviewRuntime {
	review: (practice: Practice, options?: Pick<AgentOptions, "phase" | "label">) => Promise<Result>;
	save: (practice: Practice, result: unknown) => Promise<void>;
}
let bound: ReviewRuntime | undefined;

export function bindReview(value: ReviewRuntime): void {
	if (bound !== undefined) {
		throw new Error("The review already has a runtime.");
	}
	bound = value;
}

export function reviewRuntime(): ReviewRuntime {
	if (bound === undefined) {
		throw new Error("Only review.ts can review and save a practice.");
	}
	return bound;
}
