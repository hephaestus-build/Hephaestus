import { createFileRoute } from "@tanstack/react-router";

import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { AskedQuestions } from "@/modules/reviews/checks/AskedQuestions";
import { QuestionAnswersContainer } from "@/modules/reviews/checks/QuestionAnswersContainer";
import { useReviewQuestions } from "@/modules/reviews/checks/use-review-questions";
import { ALL_WORK, unscopedSearchSchema } from "@/modules/reviews/history/lists/review-search";
import { practiceReviewsHead } from "@/modules/reviews/history/review-levels";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/checks",
)({
	validateSearch: unscopedSearchSchema,
	head: practiceReviewsHead(PAGE_LABELS["review-checks"]),
	component: ChecksRoute,
});

function ChecksRoute() {
	const { workspaceSlug } = Route.useParams();
	const read = useReviewQuestions({ workspaceSlug, ...ALL_WORK });
	return (
		<div className="space-y-4">
			<p className="max-w-prose text-sm text-muted-foreground">
				Each question that reviews answered in the last {ALL_WORK.days} days, for the work that you
				can open.
			</p>
			<AskedQuestions
				state={read.status === "ready" ? { ...read, questions: read.reviewed.questions } : read}
				renderAnswers={({ id, question }) => (
					<QuestionAnswersContainer
						workspaceSlug={workspaceSlug}
						questionId={id}
						question={question}
						{...ALL_WORK}
					/>
				)}
			/>
		</div>
	);
}
