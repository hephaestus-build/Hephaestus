import { useInfiniteQuery } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";
import { useEffect } from "react";

import { listReviewFeedbackInfiniteOptions } from "@/api/@tanstack/react-query.gen";
import type { ReviewFeedback, ReviewTraceContent } from "@/api/types.gen";
import { feedbackLevel } from "@/areas/reviews/admin/practice-reviews/review-levels";
import {
	caseContext,
	caseResults,
	type CaseResult,
} from "@/areas/reviews/review-page/review-case-model";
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
import { formatDateTime } from "@/lib/dates";
import { readRetry } from "@/lib/panel-state";
import { inlinePasskey } from "@/runtime/auth/passkey-challenge";
import { offsetPageParams, pageContents } from "@/runtime/tanstack-query/list-pages";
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
	const options = listReviewFeedbackInfiniteOptions({
		path: { workspaceSlug },
		query: { reviewId, destination: ["ON_WORK"], size: 100 },
		...inlinePasskey,
	});
	const query = useInfiniteQuery({
		...options,
		...offsetPageParams,
		enabled: canRead && destinationNote === undefined,
		gcTime: 0,
		staleTime: 0,
	});
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	// A delivery on a later page can cover an earlier result.
	const { fetchNextPage, hasNextPage, isFetching, isError } = query;
	useEffect(() => {
		if (canRead && destinationNote === undefined && hasNextPage && !isFetching && !isError) {
			void fetchNextPage();
		}
	}, [canRead, destinationNote, hasNextPage, isFetching, isError, fetchNextPage]);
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
	if (query.isPending || hasNextPage) {
		return <Skeleton className="h-16 w-full" aria-label="Loading feedback" aria-busy="true" />;
	}
	return (
		<FeedbackCards
			path={{ workspaceSlug, reviewId }}
			trace={trace}
			pieces={pageContents(query.data.pages).filter(({ destination }) => destination === "ON_WORK")}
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
	const recordedResults = caseResults(trace.practices, trace.results.shown, caseContext(trace));
	const remaining = recordedResults.filter(
		({ id, evidenceHidden }) => !evidenceHidden && !delivered.has(id),
	);
	return (
		<div className="space-y-5">
			{pieces.length > 0 && (
				<ul aria-label="Feedback on the work" className="space-y-3">
					{pieces.map((piece) => {
						const recorded = onWorkById.get(piece.id);
						const results = recordedResults.filter(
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
									{[piece.person?.displayName, formatDateTime(piece.deliveredAt ?? piece.createdAt)]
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
													<FeedbackResult path={path} result={result} />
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
					{pieces.length === 0 && delivery !== undefined && <p>{delivery}</p>}
					<ul className="divide-y rounded-md border">
						{remaining.map((result) => {
							const reason = practicePage.has(result.id)
								? "The review prepared personal feedback."
								: resultDelivery(result.id, pieces, onWorkById);
							return (
								<li className="space-y-1 p-3" key={result.id}>
									<FeedbackResult path={path} result={result} />
									<p className="text-muted-foreground">{reason}</p>
								</li>
							);
						})}
					</ul>
				</section>
			)}
			{remaining.length === 0 && pieces.length === 0 && (
				<p>{delivery ?? "No feedback on the work was recorded."}</p>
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
		return "No feedback on the work was recorded for this result.";
	}
	return piece.stopReason === null
		? definitionFor(DELIVERY_STATE_DEFS, piece.state).description
		: withholdingReasonSentence(piece.stopReason);
}

function FeedbackResult({
	path,
	result,
}: {
	path: { workspaceSlug: string; reviewId: string };
	result: CaseResult;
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
				{result.practiceName}
			</InlineLink>
			{result.context?.subject && <span>{result.context.subject.name}</span>}
			<StatusBadge def={definitionFor(OUTCOME_DEFS, result.outcome)} />
		</div>
	);
}
