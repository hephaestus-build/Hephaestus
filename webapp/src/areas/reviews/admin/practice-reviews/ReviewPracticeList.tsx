import type {
	ReviewDetail,
	ReviewPractice,
	ReviewTrace,
	ReviewTraceFeedbackOnWork,
} from "@/api/types.gen";
import { PlannedPracticeList } from "@/areas/reviews/practice-trace/PlannedPracticeList";
import { DELIVERY_STATE_DEFS } from "@/areas/reviews/vocabulary/delivery-state-defs";
import {
	WITHHELD_CONTENT,
	withheldContentWords,
} from "@/areas/reviews/vocabulary/review-content-state";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import {
	isPartialDelivery,
	OWN_DELIVERY_STATE_DEFS,
} from "@/components/practice-vocabulary/own-delivery-state-defs";
import { isActiveReview } from "@/components/practice-vocabulary/review-status-defs";
import { InlineLink } from "@/components/ui/inline-link";
import { ProviderLink } from "@/integrations/items/ProviderLink";
import { address } from "@/lib/external-address";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";
import { ReviewRecordLink } from "./ReviewRecordLink";

import { feedbackLevel, practiceLevel, resultLevel } from "./review-levels";
import {
	hasOneObservation,
	onlyObservation,
	plannedPractice,
	readsManyFiles,
	type TracedObservation,
} from "./review-practices";
import { ReviewListLink } from "./ReviewListLink";

export interface ReviewPracticeListProps {
	workspaceSlug: string;
	review: ReviewDetail;
	/** What each observation says and the feedback that rests on it. The list stands without it. */
	trace?: PanelState<{ trace: ReviewTrace }>;
}

/** Every planned practice of a review, with its observation or why there is none, and its feedback. */
export function ReviewPracticeList({ workspaceSlug, review, trace }: ReviewPracticeListProps) {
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
	// The trace holds the first 200 observations that a review recorded,
	const undescribed =
		content === null
			? 0
			: review.practices.filter(
					(practice) =>
						hasOneObservation(practice) && onlyObservation(content, practice) === undefined,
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
					detail: (
						<PracticeDetail
							review={review}
							practice={practice}
							observation={content === null ? undefined : onlyObservation(content, practice)}
						/>
					),
				}))}
				practiceLink={(practiceSlug) => (
					<ReviewRecordLink entry={practiceLevel(practiceSlug)} single />
				)}
				outcomeLink={(practiceSlug, outcome) => (
					<ReviewListLink
						workspaceSlug={workspaceSlug}
						destination={{
							list: "results",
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
					Loading what each observation says and its feedback.
				</p>
			)}
			{trace?.status === "error" && (
				<QueryErrorAlert
					error={trace.error}
					title="We could not load what each observation says and its feedback"
					pending={trace.pending}
					onRetry={trace.onRetry}
				/>
			)}
			{content !== null && !content.feedback.loaded && (
				<p className="text-sm text-muted-foreground">
					We could not load the feedback on these observations. There may be feedback that this list
					does not show.
				</p>
			)}
			{undescribed > 0 && (
				<p className="text-xs text-muted-foreground">
					{undescribed === 1
						? "One observation of this review is not described here."
						: `${formatNumber(undescribed)} observations of this review are not described here.`}{" "}
					Select an outcome to read what it says.
				</p>
			)}
		</div>
	);
}

function PracticeDetail({
	review,
	practice,
	observation,
}: {
	review: ReviewDetail;
	practice: ReviewPractice;
	observation: TracedObservation | undefined;
}) {
	const files = readsManyFiles(review, practice) ? itemCountsLine(practice) : "";
	return (
		<>
			{observation !== undefined && <Observation {...observation} />}
			{files !== "" && <span className="block text-xs text-muted-foreground">Files: {files}</span>}
		</>
	);
}

function Observation({ result, onWork, onPracticePage }: TracedObservation) {
	return (
		<>
			{result.evidenceHidden && (
				<span className="block text-muted-foreground">{WITHHELD_CONTENT.UNAVAILABLE}</span>
			)}
			{hasText(result.summary) && (
				<InlineLink className="block" render={<ReviewRecordLink entry={resultLevel(result.id)} />}>
					{result.summary}
				</InlineLink>
			)}
			{onWork.map((feedback) => {
				const posted = [
					...new Set(
						feedback.comments.flatMap(({ state, url }) =>
							state === "POSTED" ? (address(url ?? undefined)?.href ?? []) : [],
						),
					),
				];
				return (
					<span key={feedback.id} className="flex flex-wrap gap-x-3 text-xs text-muted-foreground">
						<InlineLink render={<ReviewRecordLink entry={feedbackLevel(feedback.id)} />}>
							Feedback on the work: {deliveryLabel(feedback).toLowerCase()}
						</InlineLink>
						{posted.map((href, index) => (
							<ProviderLink key={href} href={href}>
								{posted.length === 1 ? "Comment" : `Comment ${index + 1}`}
							</ProviderLink>
						))}
						{posted.length === 0 &&
							feedback.comments.some((comment) => comment.state === "REMOVED") && (
								<span>Comment removed</span>
							)}
					</span>
				);
			})}
			{onPracticePage && (
				<span className="block text-xs text-muted-foreground">
					Feedback prepared for the practice page
				</span>
			)}
		</>
	);
}

function deliveryLabel({ state, deliveredAt }: ReviewTraceFeedbackOnWork): string {
	const partial = isPartialDelivery({ destination: "ON_WORK", state, deliveredAt });
	return definitionFor(partial ? OWN_DELIVERY_STATE_DEFS : DELIVERY_STATE_DEFS, state).label;
}

function itemCountsLine({ itemCounts }: ReviewPractice): string {
	const { reviewed, withheld, notReviewed, listed } = itemCounts;
	const counts: { count: number; label: string }[] = [
		{ count: reviewed, label: "reviewed" },
		{ count: withheld, label: "withheld" },
		{ count: notReviewed, label: "not reviewed" },
		{ count: listed, label: "listed" },
	];
	return counts
		.filter(({ count }) => count > 0)
		.map(({ count, label }) => `${formatNumber(count)} ${label}`)
		.join(", ");
}
