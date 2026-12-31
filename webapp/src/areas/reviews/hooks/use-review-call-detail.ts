import { useQuery, type QueryKey, type UseQueryOptions } from "@tanstack/react-query";
import { useState } from "react";
import { z } from "zod";
import { getMyRunStep, getStep } from "@/api/sdk.gen";

import { getMyReviewCallOptions, getReviewCallOptions } from "@/api/@tanstack/react-query.gen";
import type { ProblemDetail, ReviewCall, ReviewCallDetail } from "@/api/types.gen";
import { panelState, type PanelState } from "@/lib/panel-state";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export function useReviewCallDetail(
	path: { workspaceSlug: string; reviewId: string },
	calls: readonly ReviewCall[] | undefined,
) {
	return useCallDetail(path.workspaceSlug, undefined, calls, (callId) =>
		getReviewCallOptions({ path: { ...path, callId } }),
	);
}

export function useMyReviewCallDetail(
	{ itemId, ...path }: { workspaceSlug: string; reviewId: string; itemId: string },
	calls: readonly ReviewCall[] | undefined,
) {
	return useCallDetail(path.workspaceSlug, path.reviewId, calls, (callId) =>
		getMyReviewCallOptions({ path: { ...path, callId }, query: { itemId } }),
	);
}

const stepLink = z.strictObject({ run: z.uuid(), detailId: z.string().regex(/^[0-9a-f]{64}$/u) });
function useCallDetail<TKey extends QueryKey>(
	workspaceSlug: string,
	review: string | undefined,
	calls: readonly ReviewCall[] | undefined,
	optionsFor: (
		callId: string,
	) => UseQueryOptions<ReviewCallDetail, ProblemDetail, ReviewCallDetail, TKey>,
) {
	const [selected, select] = useState<string>();
	const callId = calls?.find((call) => call.id === selected && call.contentState === "KEPT")?.id;
	const options = optionsFor(callId ?? "");
	const query = useQuery({
		...options,
		enabled: callId !== undefined,
		gcTime: 0,
		staleTime: 0,
		refetchOnMount: "always",
		refetchInterval: 15_000,
		retry: false,
	});
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const link =
		query.isFetchedAfterMount &&
		!query.isError &&
		query.data?.id === callId &&
		query.data?.contentState === "KEPT"
			? stepLink.safeParse(query.data.answer).data
			: undefined;
	const key = ["review-step", workspaceSlug, review, callId, link] as const;
	const step = useQuery({
		queryKey: key,
		enabled: link !== undefined,
		gcTime: 0,
		retry: false,
		refetchInterval: 15_000,
		queryFn: async ({ signal }) => {
			if (!link) {
				throw new Error("Missing step");
			}
			const path = { workspaceSlug, run: link.run, path: link.detailId };
			const response =
				review === undefined
					? await getStep({ path, signal, throwOnError: true })
					: await getMyRunStep({ path: { ...path, review }, signal, throwOnError: true });
			return response.data;
		},
	});
	useQueryReadRefusal(key, step.isError, step.error);
	const state: PanelState<{ call: ReviewCallDetail; record?: string | null }> = panelState(
		query,
		(call) => {
			if (!query.isFetchedAfterMount || call.id !== callId) {
				return { status: "loading" };
			}
			if (!link) {
				return { status: "ready", call };
			}
			return panelState(step, (detail) => ({
				status: "ready" as const,
				call,
				record: detail.state === "available" ? detail.value : null,
			}));
		},
	);
	return { selected: callId, onSelect: select, state };
}
