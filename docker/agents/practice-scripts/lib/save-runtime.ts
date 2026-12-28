import type { Result } from "./result.ts";
import type { Practice } from "./workflow.ts";

export type Save = (practice: Practice, result: Result | Error) => Promise<void>;
export let saveResult: Save | undefined;

export function bindSave(save: Save): void {
	if (saveResult !== undefined) throw new Error("The review already has a runtime.");
	saveResult = save;
}
