import { QuestionAnswers } from "./QuestionAnswers";
import { type QuestionAnswersRequest, useQuestionAnswers } from "./use-question-answers";

/** Reads the answers to one question when a reader unfolds it. */
export function QuestionAnswersContainer({
	question,
	...request
}: QuestionAnswersRequest & { question: string }) {
	return (
		<QuestionAnswers
			workspaceSlug={request.workspaceSlug}
			question={question}
			view={request.work === "EVERYONE" ? "workspace" : undefined}
			state={useQuestionAnswers(request)}
		/>
	);
}
