import type { ReactNode } from "react";

import type {
	ReviewDetail,
	ReviewPractice,
	ReviewTrace,
	ReviewTraceContent,
} from "@/api/types.gen";
import { PlannedPracticeList } from "@/areas/reviews/runs/PlannedPracticeList";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import { WITHHELD_CONTENT, withheldContentWords } from "@/domain/reviews/review-content-state";
import { isActiveReview } from "@/domain/reviews/review-status-defs";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";
import { ReviewRecordLink } from "./ReviewRecordLink";

import { checkLevel } from "./record-levels";
import { practiceLevel } from "./review-levels";
import { hasOneCheck, onlyCheck, plannedPractice, type TracedCheck } from "./review-practices";
import { ReviewListLink } from "./ReviewListLink";

export interface ReviewPracticeListProps {
	workspaceSlug: string;
	review: ReviewDetail;
	/** What each check says and the feedback that rests on it. The list stands without it. */
	trace?: PanelState<{ trace: ReviewTrace }>;
	/** Draws the feedback that rests on the check of one practice. */
	renderFeedback: (check: TracedCheck) => ReactNode;
}

/** Every planned practice of a review, with its check or why there is none, and its feedback. */
export function ReviewPracticeList({
	workspaceSlug,
	review,
	trace,
	renderFeedback,
}: ReviewPracticeListProps) {
	const withheld = withheldContentWords(review.contentState);
	if (withheld !== undefined) {
		return <p className="text-sm text-muted-foreground">{withheld}</p>;
	}
	if (review.practices.length === 0) {
		return (
			<p className="text-sm text-muted-foreground">
				{isActiveReview(review.status)
					? "Practices appear here as the review reaches them."
					: "This review reached no practice, so there is nothing to list here."}
			</p>
		);
	}
	const content = trace?.status === "ready" ? trace.trace.content : null;
	// The trace holds the first 200 checks that a review recorded,
	const undescribed =
		content === null
			? 0
			: review.practices.filter(
					(practice) => hasOneCheck(practice) && onlyCheck(content, practice) === undefined,
				).length;
	const scopeOf = (practiceSlug: string) => ({
		reviewId: review.id,
		practiceSlug: [practiceSlug],
	});
	return (
		<div className="flex min-w-0 flex-col gap-2">
			<PlannedPracticeList
				practices={review.practices.map((practice) => ({
					...plannedPractice(review, practice),
					detail: checkDetail(content, practice, renderFeedback),
				}))}
				practiceLink={(practiceSlug) => (
					<ReviewRecordLink entry={practiceLevel(practiceSlug)} single />
				)}
				outcomeLink={(practiceSlug, outcome) => (
					<ReviewListLink
						workspaceSlug={workspaceSlug}
						destination={{
							list: "checks",
							search: { ...scopeOf(practiceSlug), outcome: [outcome] },
						}}
					/>
				)}
				problemsLink={(practiceSlug) => (
					<ReviewListLink
						workspaceSlug={workspaceSlug}
						destination={{ list: "problems", search: scopeOf(practiceSlug) }}
					/>
				)}
			/>
			{trace?.status === "loading" && (
				<p className="text-xs text-muted-foreground">
					Loading what each check says and its feedback.
				</p>
			)}
			{trace?.status === "error" && (
				<QueryErrorAlert
					error={trace.error}
					title="We could not load what each check says and its feedback"
					pending={trace.pending}
					onRetry={trace.onRetry}
				/>
			)}
			{content !== null && !content.feedback.loaded && (
				<p className="text-sm text-muted-foreground">
					We could not load the feedback on these checks. There may be feedback that this list does
					not show.
				</p>
			)}
			{undescribed > 0 && (
				<p className="text-xs text-muted-foreground">
					{undescribed === 1
						? "One check of this review is not described here."
						: `${formatNumber(undescribed)} checks of this review are not described here.`}{" "}
					Select an outcome to read what it says.
				</p>
			)}
		</div>
	);
}

function checkDetail(
	content: ReviewTraceContent | null,
	practice: ReviewPractice,
	renderFeedback: ReviewPracticeListProps["renderFeedback"],
) {
	const check = content === null ? undefined : onlyCheck(content, practice);
	return check && <Check check={check.check} feedback={renderFeedback(check)} />;
}

function Check({ check, feedback }: Pick<TracedCheck, "check"> & { feedback: ReactNode }) {
	return (
		<>
			{check.evidenceHidden && (
				<span className="block text-muted-foreground">{WITHHELD_CONTENT.UNAVAILABLE}</span>
			)}
			{hasText(check.summary) && (
				<InlineLink className="block" render={<ReviewRecordLink entry={checkLevel(check.id)} />}>
					{check.summary}
				</InlineLink>
			)}
			{feedback}
		</>
	);
}
