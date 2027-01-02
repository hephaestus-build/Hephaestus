import { hashKey, skipToken, useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useRef, useState } from "react";
import {
	getItemEvaluationTraceOptions,
	getEvaluationTraceLineageOptions,
	getReviewOptions,
	listPracticesOptions,
	listReviewChecksOptions,
} from "@/api/@tanstack/react-query.gen";
import type { ItemEvent, ItemTrace, Practice, ReviewLineage } from "@/api/types.gen";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { ItemReference } from "@/domain/items/ItemReference";
import { type RecordRef } from "@/domain/reviews/review-runs";
import { REVIEW_RECORD_LABELS } from "@/domain/reviews/review-runs";
import { isActiveReview } from "@/domain/reviews/review-status-defs";
import { combineReadFailures, keepsLastRead } from "@/lib/panel-state";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";
import { ACTIVE_POLL_MS } from "@/runtime/tanstack-query/query-defaults";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import type { TraceNode } from "./review-trace";
import { useTraceDisplay } from "./trace-display";
import { ALL_STEPS, type TraceFilter } from "./trace-filter";
import { type TraceChainState, TraceLevel } from "./TraceLevel";
import { type ReviewLineageTarget, useReviewLineage } from "./use-review-lineage";

interface LevelReadProps {
	workspaceSlug: string;
	nested: boolean;
	path: LevelPath;
}

function practiceName(practice: Practice): string | undefined {
	return practice.currentVersion.definition?.name ?? practice.currentVersion.name ?? undefined;
}

// ------------------------------------------------------------------------------------------------
// The trace
// ------------------------------------------------------------------------------------------------

/** The check that records a problem, from the edge the lineage draws to it. */
function recordingResult(
	lineage: ReviewLineage | undefined,
	problemId: string,
): string | undefined {
	const from = lineage?.edges.find(
		(edge) => edge.relation === "RECORDS" && edge.to === `problem:${problemId}`,
	)?.from;
	return from?.startsWith("check:") === true ? from.slice("check:".length) : undefined;
}

function hereOf(
	record: RecordRef,
	newestResult: string | undefined,
	lineage: ReviewLineage | undefined,
): TraceNode | undefined {
	switch (record.kind) {
		case "review": {
			return { kind: "review" };
		}
		case "item": {
			return { kind: "work" };
		}
		case "check":
		case "feedback": {
			return { kind: record.kind, id: record.id };
		}
		case "problem": {
			// A trace has no step per problem, so it stands on the check that records it.
			const check = recordingResult(lineage, record.id);
			return check === undefined ? undefined : { kind: "check", id: check };
		}
		case "practice": {
			return newestResult === undefined ? undefined : { kind: "check", id: newestResult };
		}
	}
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

function traceDescription(record: RecordRef): string | undefined {
	switch (record.kind) {
		case "practice": {
			return "The trace of its newest check, narrowed to the practice.";
		}
		case "problem": {
			return "The trace of the check that records this problem. Feedback shows under that check; open a feedback to see which problem it rests on.";
		}
		case "review":
		case "check":
		case "feedback":
		case "item": {
			return undefined;
		}
	}
}

/** What the trace's head calls what it stands on. */
function traceTitle(
	record: RecordRef,
	lineage: ReviewLineage | undefined,
	practice: string | undefined,
) {
	const item = lineage?.nodes.find((node) => node.kind === "ITEM")?.item ?? undefined;
	const work = item ? (
		<ItemReference to={item.reference} level="short" interactive={false} />
	) : (
		"the work"
	);
	switch (record.kind) {
		case "review": {
			return <>Review of {work}</>;
		}
		case "check": {
			const check = lineage?.nodes.find((node) => node.check?.id === record.id)?.check;
			return check === undefined || check === null
				? REVIEW_RECORD_LABELS.check
				: (check.summary ?? check.practiceName);
		}
		case "problem": {
			const problem = lineage?.nodes.find((node) => node.problem?.id === record.id)?.problem;
			return problem?.summary ?? REVIEW_RECORD_LABELS.problem;
		}
		case "feedback": {
			return <>Feedback on {work}</>;
		}
		case "item": {
			return item ? (
				<ItemReference to={item.reference} level="named" interactive={false} />
			) : (
				REVIEW_RECORD_LABELS.item
			);
		}
		case "practice": {
			return practice ?? REVIEW_RECORD_LABELS.practice;
		}
	}
}

function latestEvent(trace: ItemTrace): ItemEvent | undefined {
	let latest: ItemEvent | undefined;
	for (const event of trace.events) {
		if (latest === undefined || event.occurredAt > latest.occurredAt) {
			latest = event;
		}
	}
	return latest;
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

function useTraceReview(
	workspaceSlug: string,
	target: ReviewLineageTarget | undefined,
	reviewId: string | undefined,
) {
	const reviewOptions = getReviewOptions({ path: { workspaceSlug, reviewId: reviewId ?? "" } });
	const reviewQuery = useQuery({
		...reviewOptions,
		queryFn: reviewId === undefined ? skipToken : reviewOptions.queryFn,
		refetchInterval: ({ state }) =>
			state.data !== undefined && isActiveReview(state.data.status) ? ACTIVE_POLL_MS : false,
	});
	useQueryReadRefusal(reviewOptions.queryKey, reviewQuery.isError, reviewQuery.error);
	const current = reviewQuery.data;
	const keepsReview = keepsLastRead(reviewQuery);
	const review = reviewQuery.isError && !keepsReview ? undefined : current;
	const queryClient = useQueryClient();
	const lineageOptions = getEvaluationTraceLineageOptions({
		path: { workspaceSlug },
		query: target ?? { kind: "REVIEW" },
	});
	const key = hashKey(lineageOptions.queryKey);
	// Feedback can settle after execution; refresh the same selected chain once when its review ends.
	const settled = current !== undefined && !isActiveReview(current.status);
	const previous = useRef<{ key: string; reviewId: string; settled: boolean } | undefined>(
		undefined,
	);
	useEffect(() => {
		const before = previous.current;
		previous.current =
			reviewId === undefined || current === undefined ? undefined : { key, reviewId, settled };
		if (before?.key === key && before.reviewId === reviewId && !before.settled && settled) {
			void queryClient.invalidateQueries({ queryKey: lineageOptions.queryKey, exact: true });
		}
	});
	return { reviewQuery, review, keepsReview };
}

export function TraceLevelContainer({
	labelEvent,
	practicesEnabled,
	workspaceSlug,
	nested,
	path,
	record,
	onOpen,
}: LevelReadProps & {
	labelEvent: (name: string) => string;
	practicesEnabled?: boolean;
	record: RecordRef;
	onOpen: (record: RecordRef) => void;
}) {
	const practiceFilter: TraceFilter =
		record.kind === "practice" ? { kind: "practice", practiceSlug: record.id } : ALL_STEPS;
	const [display, setDisplay] = useTraceDisplay();
	const [filter, setFilter] = useState<TraceFilter>(practiceFilter);

	const newestOptions = listReviewChecksOptions({
		path: { workspaceSlug },
		query: { practiceSlug: record.id, size: 1 },
	});
	const newestQuery = useQuery({
		...newestOptions,
		queryFn: record.kind === "practice" ? newestOptions.queryFn : skipToken,
	});
	const newest = newestQuery.data?.content[0];
	const practicesOptions = listPracticesOptions({ path: { workspaceSlug } });
	const practices = useQuery({
		...practicesOptions,
		queryFn: record.kind === "practice" ? practicesOptions.queryFn : skipToken,
	}).data;

	const { itemId, traced, askChain } = useRecordedItem(workspaceSlug, record);
	const target = askChain ? lineageTarget(record, newest?.id) : undefined;
	const lineage = useReviewLineage(workspaceSlug, target);
	let chain: TraceChainState = { status: "none" };
	if (lineage !== undefined) {
		chain = lineage;
	} else if (record.kind === "practice" && newestQuery.isPending) {
		chain = { status: "loading" };
	} else if (itemId !== undefined) {
		if (traced.isPending) {
			chain = { status: "loading" };
		} else if (traced.isSuccess) {
			const event = latestEvent(traced.data);
			if (event !== undefined) {
				chain = {
					status: "unreviewed",
					item: traced.data.item,
					event,
					eventLabel: labelEvent(event.name),
				};
			}
		}
	}

	const ready = chain.status === "ready" ? chain.lineage : undefined;
	const reviewId = ready?.nodes.find((node) => node.kind === "REVIEW")?.review?.id;
	const { reviewQuery, review, keepsReview } = useTraceReview(workspaceSlug, target, reviewId);
	let refreshFailure: RefreshFailure | undefined = keepsReview
		? combineReadFailures([reviewQuery])
		: undefined;
	if (lineage?.status === "ready" && lineage.refreshFailure !== undefined) {
		if (review !== undefined && review.contentState !== "SHOWN") {
			// The review's content ended after this trace was read.
			chain = { status: "error", ...lineage.refreshFailure };
		} else {
			refreshFailure = lineage.refreshFailure;
		}
	}
	if (chain.status === "ready" && !keepsReview) {
		chain = combineReadFailures([reviewQuery]) ?? chain;
	}
	const practice = practices?.find((candidate) => candidate.slug === record.id);
	return (
		<TraceLevel
			nested={nested}
			path={path}
			title={traceTitle(
				record,
				ready,
				(practice && practiceName(practice)) ?? newest?.practiceName,
			)}
			description={traceDescription(record)}
			chain={chain}
			refreshFailure={chain.status === "ready" ? refreshFailure : undefined}
			here={hereOf(record, newest?.id, ready)}
			onOpen={onOpen}
			display={display}
			onDisplayChange={setDisplay}
			filter={filter}
			onFilterChange={setFilter}
			workRecord={record.kind === "item" ? record : undefined}
			practicesEnabled={practicesEnabled}
			review={review}
			origin={review?.origin}
		/>
	);
}
