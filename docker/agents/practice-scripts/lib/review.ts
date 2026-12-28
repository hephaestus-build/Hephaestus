import { saveRuntime, type Save } from "./save-runtime.ts";

export const save: Save = async (practice, result) => saveRuntime()(practice, result);
