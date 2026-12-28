import { useQuery } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";

import { listReviewFeedbackOptions } from "@/api/@tanstack/react-query.gen";
import type { ReviewTraceContent } from "@/api/types.gen";
import { feedbackLevel } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { DELIVERY_STATE_DEFS } from "@/areas/reviews/vocabulary/delivery-state-defs";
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
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { readRetry } from "@/lib/panel-state";
import { inlinePasskey } from "@/runtime/auth/passkey-challenge";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export function StaffReviewFeedback({
	workspaceSlug,
	reviewId,
	trace,
	destinationNote,
}: {
	workspaceSlug: string;
	reviewId: string;
	trace: ReviewTraceContent | undefined;
	destinationNote?: string;
}) {
	const allowed = trace?.feedback.loaded === true && destinationNote === undefined;
	const options = listReviewFeedbackOptions({
		path: { workspaceSlug },
		query: { reviewId, destination: ["ON_WORK"] },
		...inlinePasskey,
	});
	const query = useQuery({ ...options, enabled: allowed, gcTime: 0, staleTime: 0 });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	if (destinationNote !== undefined) {
		return <p>{destinationNote}</p>;
	}
	if (!allowed) {
		return <p>Feedback is unavailable to you.</p>;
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
	const pieces = query.data.content.filter(({ destination }) => destination === "ON_WORK");
	const delivery = feedbackSentence(
		trace.feedbackAfterReview,
		"work",
		nothingPostedSentence(pieces),
	);
	return (
		<div className="space-y-3">
			{delivery !== undefined && <p>{delivery}</p>}
			{pieces.length === 0 && delivery === undefined && (
				<p>No feedback on the work was recorded.</p>
			)}
			<ul className="divide-y">
				{pieces.map((piece) => {
					const basis = trace.feedback.onWork.find(({ id }) => id === piece.id)?.resultIds ?? [];
					const results = trace.results.shown.filter(({ id }) => basis.includes(id));
					return (
						<li key={piece.id} className="space-y-2 py-3">
							<div className="flex flex-wrap items-center gap-2">
								<StatusBadge def={definitionFor(DELIVERY_STATE_DEFS, piece.state)} />
								{piece.person?.displayName != null && <span>{piece.person.displayName}</span>}
							</div>
							{piece.stopReason !== null && <p>{withholdingReasonSentence(piece.stopReason)}</p>}
							{!piece.textHidden && piece.bodyPreview !== null && <p>{piece.bodyPreview}</p>}
							{results.length > 0 && (
								<ul className="space-y-1">
									{results.map((result) => (
										<li key={result.id}>
											<InlineLink
												render={
													<Link
														to="/w/$workspaceSlug/reviews/$reviewId"
														params={{ workspaceSlug, reviewId }}
														search={{ result: result.id, view: "evidence" }}
													/>
												}
											>
												{result.summary ?? "Result"}
											</InlineLink>
										</li>
									))}
								</ul>
							)}
							<p>{copyCountsSentence(piece.copyCounts)}</p>
							<InlineLink render={<DetailStackLink entry={feedbackLevel(piece.id)} single />}>
								Feedback record and copies
							</InlineLink>
						</li>
					);
				})}
			</ul>
		</div>
	);
}
