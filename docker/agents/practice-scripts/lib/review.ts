import { reviewRuntime, type ReviewRuntime } from "./save-runtime.ts";

export { agent, parallel } from "./index.ts";
export type { Practice } from "./workflow.ts";
export const review: ReviewRuntime["review"] = async (practice, options) =>
	reviewRuntime().review(practice, options);
export const save: ReviewRuntime["save"] = async (practice, result) =>
	reviewRuntime().save(practice, result);
