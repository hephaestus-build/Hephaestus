import { useQuery } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";

import { listReviewFeedbackOptions } from "@/api/@tanstack/react-query.gen";
import type { ReviewFeedback, ReviewTraceContent, ReviewTraceResult } from "@/api/types.gen";
import { feedbackLevel } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { DELIVERY_STATE_DEFS } from "@/areas/reviews/vocabulary/delivery-state-defs";
import { FEEDBACK_LOCATION_DEFS } from "@/areas/reviews/vocabulary/feedback-location-defs";
import {
	feedbackSentence,
	nothingPostedSentence,
	withholdingReasonSentence,
} from "@/areas/reviews/vocabulary/withholding-defs";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { copyCountsSentence } from "@/components/practice-vocabulary/feedback-copy-defs";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { formatCalendarDate } from "@/lib/dates";
import { readRetry } from "@/lib/panel-state";
import { inlinePasskey } from "@/runtime/auth/passkey-challenge";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

interface FeedbackCaseProps {
	workspaceSlug: string;
	reviewId: string;
	trace: ReviewTraceContent | undefined;
	destinationNote?: string;
}

export function StaffReviewFeedback({
	workspaceSlug,
	reviewId,
	trace,
	destinationNote,
}: FeedbackCaseProps) {
	const canRead = trace?.feedback.loaded === true;
	const options = listReviewFeedbackOptions({
		path: { workspaceSlug },
		query: { reviewId, destination: ["ON_WORK"] },
		...inlinePasskey,
	});
	const query = useQuery({
		...options,
		enabled: canRead && destinationNote === undefined,
		gcTime: 0,
		staleTime: 0,
	});
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	if (trace === undefined || !canRead) {
		return <p>{destinationNote ?? "Feedback is unavailable to you."}</p>;
	}
	if (destinationNote !== undefined) {
		return (
			<FeedbackCards
				path={{ workspaceSlug, reviewId }}
				trace={trace}
				pieces={[]}
				note={destinationNote}
			/>
		);
	}
	if (query.isError) {
		return (
			<QueryErrorAlert
				error={query.error}
				{...readRetry(query)}
				title="We could not load feedback"
			/>
		);
	}
	if (query.isPending) {
		return <Skeleton className="h-16 w-full" aria-label="Loading feedback" aria-busy="true" />;
	}
	return (
		<FeedbackCards
			path={{ workspaceSlug, reviewId }}
			trace={trace}
			pieces={query.data.content.filter(({ destination }) => destination === "ON_WORK")}
		/>
	);
}

function FeedbackCards({
	path,
	trace,
	pieces,
	note,
}: {
	path: { workspaceSlug: string; reviewId: string };
	trace: ReviewTraceContent;
	pieces: ReviewFeedback[];
	note?: string;
}) {
	const delivery =
		note ?? feedbackSentence(trace.feedbackAfterReview, "work", nothingPostedSentence(pieces));
	const onWorkById = new Map(trace.feedback.onWork.map((piece) => [piece.id, piece]));
	const delivered = new Set(
		pieces
			.filter(({ state }) => state === "DELIVERED")
			.flatMap(({ id }) => onWorkById.get(id)?.resultIds ?? []),
	);
	const practicePage = new Set(trace.feedback.onPracticePage.flatMap(({ resultIds }) => resultIds));
	const remaining = trace.results.shown.filter(
		({ id, evidenceHidden }) => !evidenceHidden && !delivered.has(id),
	);
	const practiceNames = new Map(
		trace.practices.map(({ practiceSlug, practiceName }) => [practiceSlug, practiceName]),
	);
	return (
		<div className="space-y-5">
			{delivery !== undefined && pieces.length === 0 && <p>{delivery}</p>}
			{pieces.length > 0 && (
				<ul aria-label="Feedback on the work" className="space-y-3">
					{pieces.map((piece) => {
						const recorded = onWorkById.get(piece.id);
						const results = trace.results.shown.filter(
							({ id, evidenceHidden }) =>
								!evidenceHidden && recorded?.resultIds.includes(id) === true,
						);
						const words =
							piece.textHidden || recorded?.textHidden === true
								? null
								: (recorded?.text ?? piece.bodyPreview);
						return (
							<li key={piece.id} className="space-y-3 rounded-md border p-4">
								<div className="flex flex-wrap items-center justify-between gap-2">
									<h3 className="font-semibold">
										{definitionFor(FEEDBACK_LOCATION_DEFS, piece.location).label}
									</h3>
									<StatusBadge def={definitionFor(DELIVERY_STATE_DEFS, piece.state)} />
								</div>
								<p className="text-muted-foreground">
									{[
										piece.person?.displayName,
										formatCalendarDate(piece.deliveredAt ?? piece.createdAt),
									]
										.filter(Boolean)
										.join(" · ")}
								</p>
								{words !== null && (
									<blockquote className="border-s-2 ps-3 leading-relaxed wrap-anywhere whitespace-pre-wrap">
										{words}
									</blockquote>
								)}
								{piece.stopReason !== null && <p>{withholdingReasonSentence(piece.stopReason)}</p>}
								{results.length > 0 && (
									<div className="space-y-2">
										<h4 className="font-medium">Based on</h4>
										<ul className="space-y-1">
											{results.map((result) => (
												<li key={result.id}>
													<FeedbackResult
														path={path}
														result={result}
														practiceName={practiceNames.get(result.practiceSlug)}
													/>
												</li>
											))}
										</ul>
									</div>
								)}
								<div className="flex flex-wrap gap-x-4 gap-y-2">
									<span className="text-muted-foreground">
										{copyCountsSentence(piece.copyCounts)}
									</span>
									<InlineLink
										tone="action"
										render={<DetailStackLink entry={feedbackLevel(piece.id)} single />}
									>
										Feedback record and copies
									</InlineLink>
								</div>
							</li>
						);
					})}
				</ul>
			)}
			{remaining.length > 0 && (
				<section aria-label="Results without feedback on the work" className="space-y-2">
					<h3 className="font-semibold">Results without feedback on the work</h3>
					<ul className="divide-y rounded-md border">
						{remaining.map((result) => (
							<li className="space-y-1 p-3" key={result.id}>
								<FeedbackResult
									path={path}
									result={result}
									practiceName={practiceNames.get(result.practiceSlug)}
								/>
								<p className="text-muted-foreground">
									{practicePage.has(result.id)
										? "Personal feedback is available to its reader."
										: (resultDelivery(result.id, pieces, onWorkById) ??
											delivery ??
											"No delivery decision was recorded.")}
								</p>
							</li>
						))}
					</ul>
				</section>
			)}
			{remaining.length === 0 && pieces.length === 0 && delivery === undefined && (
				<p>No feedback on the work was recorded.</p>
			)}
		</div>
	);
}

function resultDelivery(
	id: string,
	pieces: ReviewFeedback[],
	onWorkById: ReadonlyMap<string, ReviewTraceContent["feedback"]["onWork"][number]>,
) {
	const piece = pieces.find(
		({ id: feedbackId }) => onWorkById.get(feedbackId)?.resultIds.includes(id) === true,
	);
	if (piece === undefined) {
		return;
	}
	return piece.stopReason === null
		? definitionFor(DELIVERY_STATE_DEFS, piece.state).description
		: withholdingReasonSentence(piece.stopReason);
}

function FeedbackResult({
	path,
	result,
	practiceName,
}: {
	path: { workspaceSlug: string; reviewId: string };
	result: ReviewTraceResult;
	practiceName: string | undefined;
}) {
	return (
		<div className="flex flex-wrap items-center gap-x-3 gap-y-1">
			<InlineLink
				tone="action"
				render={
					<Link
						to="/w/$workspaceSlug/reviews/$reviewId"
						params={path}
						resetScroll
						search={{ result: result.id, view: "evidence" }}
					/>
				}
			>
				{practiceName ?? result.summary ?? "Result"}
			</InlineLink>
			<StatusBadge def={definitionFor(OUTCOME_DEFS, result.outcome)} />
		</div>
	);
}
