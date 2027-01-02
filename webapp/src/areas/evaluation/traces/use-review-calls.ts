import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { listEvaluationTraceCallsOptions } from "@/api/@tanstack/react-query.gen";
import type { ReviewDetail } from "@/api/types.gen";
import { panelState } from "@/lib/panel-state";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import type { ReviewCallsProps } from "./ReviewCalls";
import { useReviewCallDetail } from "./use-review-call-detail";

/** What the calls of one review show. Opening a call reads what it asked and what came back. */
export function useReviewCalls(
	address: { workspaceSlug: string; reviewId: string },
	review: ReviewDetail | undefined,
	state: ReviewCallsProps["state"],
) {
	const detail = useReviewCallDetail(
		address,
		review?.contentState === "SHOWN" &&
			review.audience !== "PERSONAL" &&
			state.status === "ready" &&
			state.journal.contentState === "SHOWN"
			? state.journal.calls
			: undefined,
	);
	return {
		state,
		detail,
		names: {
			people: {},
			practices: Object.fromEntries(
				review?.practices.map(({ practiceSlug, practiceName }) => [practiceSlug, practiceName]) ??
					[],
			),
		},
	};
}

export function useCalibrationCalls(path: { workspaceSlug: string; reviewId: string }) {
	const [open, setOpen] = useState(false);
	const options = listEvaluationTraceCallsOptions({ path });
	const query = useQuery({
		...options,
		enabled: open,
		gcTime: 0,
		staleTime: 0,
		retry: false,
		refetchInterval: 15_000,
	});
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const state = panelState(query, (journal) =>
		query.isFetchedAfterMount && journal.reviewId === path.reviewId
			? { status: "ready" as const, journal }
			: { status: "loading" as const },
	);
	const detail = useReviewCallDetail(
		path,
		open && state.status === "ready" && state.journal.contentState === "SHOWN"
			? state.journal.calls
			: undefined,
	);

	return {
		open,
		state,
		detail,
		onOpenChange(next: boolean) {
			setOpen(next);
			if (!next) {
				detail.onSelect(undefined);
			}
		},
	};
}
