import type { QuestionCheck } from "@/api/types.gen";
import { ItemReference } from "@/domain/items/ItemReference";
import { answerEnd } from "@/domain/reviews/check-answer";

import { CheckAnswer } from "./CheckAnswer";
import { partOf, resultOfQuestion } from "./review-answers";
import {
	RecordedInReview,
	type ReviewLinkView,
	WorkRecordList,
	type WorkRecordListState,
} from "./WorkRecordList";

export type QuestionAnswersState = WorkRecordListState<QuestionCheck>;

export interface QuestionAnswersProps {
	workspaceSlug: string;
	/** The question in the words of today. An answer to other words shows those. */
	question: string;
	state: QuestionAnswersState;
	view?: ReviewLinkView;
}

/** The answers that reviews gave to one question, the newest first, each with the work it is about. */
export function QuestionAnswers({ workspaceSlug, question, state, view }: QuestionAnswersProps) {
	return (
		<WorkRecordList
			label={`Answers: ${question}`}
			items="answers"
			empty={{
				title: "No answers in this time",
				description:
					"An answer appears here when a review asks this question about work that you can open.",
			}}
			state={state}
			renderRow={(check) => (
				<Answer
					workspaceSlug={workspaceSlug}
					check={check}
					view={view}
					asked={check.question === question ? undefined : check.question}
				/>
			)}
		/>
	);
}

function Answer({
	workspaceSlug,
	check,
	asked,
	view,
}: {
	workspaceSlug: string;
	check: QuestionCheck;
	/** The words of the question at the time, where they differ from the ones of today. */
	asked?: string;
	view?: ReviewLinkView;
}) {
	const { work, reviewId, occurredAt, endReason } = check;
	const part = partOf(check);
	return (
		<>
			<div className="flex min-w-0 flex-col gap-0.5">
				<ItemReference to={work.reference} level="placed" />
				{part !== undefined && (
					<span className="text-xs wrap-anywhere text-muted-foreground">{part}</span>
				)}
			</div>
			<CheckAnswer result={resultOfQuestion(check)} />
			{asked !== undefined && (
				<p className="text-xs wrap-anywhere text-muted-foreground">
					Asked at the time: <q>{asked}</q>
				</p>
			)}
			{endReason !== undefined && (
				<p className="text-xs text-muted-foreground">{answerEnd(endReason)}</p>
			)}
			<RecordedInReview
				workspaceSlug={workspaceSlug}
				reviewId={reviewId}
				work={work}
				timeLabel="Work from"
				at={occurredAt}
				view={view}
			/>
		</>
	);
}
