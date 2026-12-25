import type {
	ReviewDetail,
	ReviewPractice,
	ReviewTrace,
	ReviewTraceFeedbackOnWork,
} from "@/api/types.gen";
import { PlannedPracticeList } from "@/areas/reviews/practice-trace/PlannedPracticeList";
import { PracticeScriptFixLink } from "@/areas/reviews/practice-trace/PracticeScriptFixLink";
import { DELIVERY_STATE_DEFS } from "@/areas/reviews/vocabulary/delivery-state-defs";
import { practiceScriptFix } from "@/areas/reviews/vocabulary/practice-script-run-status-defs";
import {
	WITHHELD_CONTENT,
	withheldContentWords,
} from "@/areas/reviews/vocabulary/review-content-state";
import { InlineLink } from "@/components/common/InlineLink";
import type { PanelState } from "@/components/common/panel-state";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { definitionFor } from "@/components/common/status-def";
import { useNow } from "@/components/common/use-now";
import { DetailStackLink } from "@/components/layout/detail-drawer/DetailStackLink";
import {
	isPartialDelivery,
	OWN_DELIVERY_STATE_DEFS,
} from "@/components/practice-vocabulary/own-delivery-state-defs";
import { isActiveReview } from "@/components/practice-vocabulary/review-status-defs";
import { formatNumber } from "@/lib/numbers";
import { hasText } from "@/lib/text";

import { feedbackLevel, practiceLevel, resultLevel } from "./review-levels";
import {
	hasOneObservation,
	onlyObservation,
	plannedPractice,
	readsManyFiles,
	reviewElapsedMs,
	type TracedObservation,
	waitToStart,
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
	const now = useNow();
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
	// The trace holds the first 200 observations that a review recorded, and never one that it reused.
	const undescribed =
		content === null
			? 0
			: review.practices.filter(
					(practice) =>
						practice.itemCounts.reused === 0 &&
						hasOneObservation(practice) &&
						onlyObservation(content, practice) === undefined,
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
							workspaceSlug={workspaceSlug}
							review={review}
							practice={practice}
							observation={content === null ? undefined : onlyObservation(content, practice)}
						/>
					),
				}))}
				sharedSteps={waitToStart(review)}
				elapsedMs={reviewElapsedMs(review, now)}
				emptyCells={emptyCells(review)}
				practiceLink={(practiceSlug) => (
					<DetailStackLink entry={practiceLevel(practiceSlug)} single />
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

/** Why a cell can be empty in this review, where a missing value is not simply not stored. */
function emptyCells(review: ReviewDetail): string | undefined {
	if (review.audience.kind === "PERSONAL") {
		return "An empty cell means that the practice has not run, that the value is not stored, or that Hephaestus does not show it for a personal review.";
	}
	if (review.practices.some((practice) => readsManyFiles(review, practice))) {
		return "An empty cell means that the practice has not run, that it ran once for each file, or that the value is not stored.";
	}
	return undefined;
}

function PracticeDetail({
	workspaceSlug,
	review,
	practice,
	observation,
}: {
	workspaceSlug: string;
	review: ReviewDetail;
	practice: ReviewPractice;
	observation: TracedObservation | undefined;
}) {
	const { script } = practice;
	// While the review runs, an unfinished run is the one of an earlier attempt, and this one can still finish.
	const superseded = isActiveReview(review.status) && script?.status !== "FAILED";
	const fix = script === null || superseded ? undefined : practiceScriptFix(script);
	const files = readsManyFiles(review, practice) ? itemCountsLine(practice) : "";
	return (
		<>
			{observation !== undefined && <Observation {...observation} />}
			{files !== "" && <span className="block text-xs text-muted-foreground">Files: {files}</span>}
			{script?.status === "FAILED" && hasText(script.error) && (
				<code className="block font-mono text-xs wrap-anywhere text-muted-foreground">
					{script.error}
				</code>
			)}
			{script?.status === "FAILED" && review.audience.kind === "PERSONAL" && (
				<span className="block text-xs text-pretty text-muted-foreground">
					Hephaestus does not show script errors of a personal review. To read them, try the
					practice.
				</span>
			)}
			{fix !== undefined && (
				<span className="block text-xs">
					<PracticeScriptFixLink
						workspaceSlug={workspaceSlug}
						practiceSlug={practice.practiceSlug}
						practiceName={practice.practiceName}
						fix={fix}
					/>
				</span>
			)}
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
				<InlineLink
					className="block text-pretty"
					render={<DetailStackLink entry={resultLevel(result.id)} />}
				>
					{result.summary}
				</InlineLink>
			)}
			{onWork.map((feedback) => {
				const posted = feedback.comments.find((comment) => hasText(comment.url));
				return (
					<span key={feedback.id} className="flex flex-wrap gap-x-3 text-xs text-muted-foreground">
						<InlineLink render={<DetailStackLink entry={feedbackLevel(feedback.id)} />}>
							Feedback on the work: {deliveryLabel(feedback).toLowerCase()}
						</InlineLink>
						{hasText(posted?.url) && (
							<InlineLink href={posted.url} external>
								Open the comment
							</InlineLink>
						)}
						{posted === undefined &&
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
	const { reviewed, reused, withheld, notReviewed, listed } = itemCounts;
	const counts: { count: number; label: string }[] = [
		{ count: reviewed - reused, label: "reviewed" },
		{ count: reused, label: "reused" },
		{ count: withheld, label: "withheld" },
		{ count: notReviewed, label: "not reviewed" },
		{ count: listed, label: "listed" },
	];
	return counts
		.filter(({ count }) => count > 0)
		.map(({ count, label }) => `${formatNumber(count)} ${label}`)
		.join(", ");
}
