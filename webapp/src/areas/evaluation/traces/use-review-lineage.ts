import { skipToken, useQuery } from "@tanstack/react-query";

import {
	getItemEvaluationTraceOptions,
	getEvaluationTraceLineageOptions,
} from "@/api/@tanstack/react-query.gen";
import type { GetEvaluationTraceLineageData, ReviewLineage } from "@/api/types.gen";
import type { RecordRef } from "@/domain/reviews/review-runs";
import { isActiveReview } from "@/domain/reviews/review-status-defs";
import {
	combineReadFailures,
	keepsLastRead,
	lastReadState,
	type PanelState,
} from "@/lib/panel-state";
import { problemStatusOf } from "@/lib/problem-detail";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";
import { ACTIVE_POLL_MS, retryQuery } from "@/runtime/tanstack-query/query-defaults";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export type ReviewLineageTarget = GetEvaluationTraceLineageData["query"];

/** Read lineage independently so its failure cannot hide the record itself. */
export function useReviewLineage(
	workspaceSlug: string,
	target: ReviewLineageTarget | undefined,
): PanelState<{ lineage: ReviewLineage; refreshFailure?: RefreshFailure }> | undefined {
	const options = getEvaluationTraceLineageOptions({
		path: { workspaceSlug },
		query: target ?? { kind: "REVIEW" },
	});
	const query = useQuery({
		...options,
		queryFn: target === undefined ? skipToken : options.queryFn,
		retry: retryQuery,
		refetchInterval: ({ state }) =>
			state.data?.nodes.some(
				(node) => node.review !== null && isActiveReview(node.review.status),
			) === true
				? ACTIVE_POLL_MS
				: false,
	});
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	if (target === undefined || problemStatusOf(query.error) === 404) {
		return undefined;
	}
	return lastReadState(query, (lineage) => ({
		status: "ready" as const,
		lineage,
		...(keepsLastRead(query) && { refreshFailure: combineReadFailures([query]) }),
	}));
}

function lineageTarget(
	record: RecordRef,
	newestResult: string | undefined,
): ReviewLineageTarget | undefined {
	switch (record.kind) {
		case "review": {
			return { kind: "REVIEW", reviewId: record.id };
		}
		case "check": {
			return { kind: "CHECK", checkId: record.id };
		}
		case "problem": {
			return { kind: "PROBLEM", problemId: record.id };
		}
		case "feedback": {
			return { kind: "FEEDBACK", feedbackId: record.id };
		}
		case "item": {
			return { kind: "ITEM", itemId: record.id };
		}
		case "practice": {
			return newestResult === undefined ? undefined : { kind: "CHECK", checkId: newestResult };
		}
	}
}

// Items with no review have no lineage graph; use their latest recorded event instead.
function useRecordedItem(workspaceSlug: string, record: RecordRef) {
	const itemId = record.kind === "item" ? record.id : undefined;
	const traceOptions = getItemEvaluationTraceOptions({
		path: { workspaceSlug, itemId: itemId ?? "" },
	});
	const traced = useQuery({
		...traceOptions,
		queryFn: itemId === undefined ? skipToken : traceOptions.queryFn,
	});
	const withoutReview = traced.isSuccess && traced.data.reviews.length === 0;
	const askChain = itemId === undefined || !(traced.isPending || withoutReview);
	return { itemId, traced, askChain };
}

export function useRecordLineage(
	workspaceSlug: string,
	record: RecordRef,
	newestResult: string | undefined,
) {
	const { itemId, traced, askChain } = useRecordedItem(workspaceSlug, record);
	const target = askChain ? lineageTarget(record, newestResult) : undefined;
	const lineage = useReviewLineage(workspaceSlug, target);
	const reviewId =
		lineage?.status === "ready"
			? lineage.lineage.nodes.find((node) => node.kind === "REVIEW")?.review?.id
			: undefined;
	return { itemId, traced, target, lineage, reviewId };
}
