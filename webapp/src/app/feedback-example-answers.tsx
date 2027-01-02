import type { ReviewAnswers as Answers } from "@/api/types.gen";
import { ReviewAnswers } from "@/modules/reviews/history/answers/ReviewAnswers";

/** The answers in the public example. Its Findings name no practice, and nobody can dispute them. */
export function renderExampleAnswers(answers: Answers) {
	return <ReviewAnswers answers={answers} practiceLink={() => <span />} />;
}
