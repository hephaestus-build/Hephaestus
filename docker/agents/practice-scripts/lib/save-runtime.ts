import type { Result } from "./result.ts";
import type { Practice } from "./workflow.ts";

export type Save = (practice: Practice, result: Result | Error) => Promise<void>;
let saveResult: Save | undefined;

export function bindSave(save: Save): void {
	if (saveResult !== undefined) {
		throw new Error("The review already has a runtime.");
	}
	saveResult = save;
}

export function saveRuntime(): Save {
	if (saveResult === undefined) {
		throw new Error("Only review.ts can save a result.");
	}
	return saveResult;
}
