import { useNavigate } from "@tanstack/react-router";

import type { ReviewDetail } from "@/api/types.gen";
import { recordLevel, type RecordRef } from "@/areas/reviews/admin/practice-reviews/review-layers";
import { ReviewLineageGraph } from "@/areas/reviews/admin/practice-reviews/ReviewLineageGraph";
import { FULL_TRACE_DISPLAY } from "@/areas/reviews/admin/practice-reviews/trace-display";
import { useReviewLineage } from "@/areas/reviews/hooks/use-review-lineage";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Skeleton } from "@/components/ui/skeleton";

export function ReviewLineageRead({
	workspaceSlug,
	review,
	results,
}: {
	results?: readonly { id: string }[];
	workspaceSlug: string;
	review: ReviewDetail;
}) {
	const navigate = useNavigate();
	const lineage = useReviewLineage(workspaceSlug, { kind: "REVIEW", reviewId: review.id }, true);
	if (lineage === undefined) {
		return <p className="text-muted-foreground">Review history is unavailable.</p>;
	}
	const open = (record: RecordRef) => {
		if (record.kind === "item") {
			void navigate({
				to: "/w/$workspaceSlug/work/$itemId",
				params: { workspaceSlug, itemId: record.id },
			});
		} else if (record.kind === "review") {
			void navigate({
				to: "/w/$workspaceSlug/reviews/$reviewId",
				params: { workspaceSlug, reviewId: record.id },
			});
		} else if (
			record.kind === "result" &&
			results?.some((result) => result.id === record.id) === true
		) {
			void navigate({
				to: "/w/$workspaceSlug/reviews/$reviewId",
				params: { workspaceSlug, reviewId: review.id },
				search: { view: "evidence", result: record.id },
				hash: `result-${record.id}`,
			});
		} else {
			// Lineage lists recent results. The review page shows a bounded set with changes first.
			const to = {
				feedback: "/w/$workspaceSlug/admin/practices/reviews/feedback",
				problem: "/w/$workspaceSlug/admin/practices/reviews/problems",
				result: "/w/$workspaceSlug/admin/practices/reviews/results",
				practice: "/w/$workspaceSlug/admin/practices/reviews/results",
			} as const;
			void navigate({
				to: to[record.kind],
				params: { workspaceSlug },
				search: { reviewId: review.id, ...detailSearch(recordLevel(record)) },
			});
		}
	};
	return (
		<>
			{lineage.status === "loading" && (
				<Skeleton
					aria-busy="true"
					aria-label="Loading evidence and delivery"
					className="h-28 w-full"
				/>
			)}
			{lineage.status === "error" && (
				<QueryErrorAlert {...lineage} title="We could not load evidence and delivery" />
			)}
			{lineage.status === "ready" && (
				<>
					{lineage.refreshFailure !== undefined && (
						<QueryErrorAlert
							{...lineage.refreshFailure}
							title="Evidence and delivery may be out of date"
						/>
					)}
					<ReviewLineageGraph
						lineage={lineage.lineage}
						review={review}
						origin={review.origin}
						defaultDisplay={FULL_TRACE_DISPLAY}
						onOpen={open}
					/>
				</>
			)}
		</>
	);
}
