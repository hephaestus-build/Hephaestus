import { saveResult, type Save } from "./save-runtime.ts";

export const save: Save = (practice, result) => {
	if (saveResult === undefined) throw new Error("Only review.ts can save a result.");
	return saveResult(practice, result);
};
