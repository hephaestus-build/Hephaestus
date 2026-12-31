import { loadQuestionForm } from "./ReviewControls";

/** A story that opens the form has its code before the press: the time of a download is not what it checks. */
export async function questionFormLoader() {
	await loadQuestionForm();
}
