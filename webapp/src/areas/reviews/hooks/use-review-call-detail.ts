import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { z } from "zod";
import { getStep } from "@/api/sdk.gen";

import { getReviewCallOptions } from "@/api/@tanstack/react-query.gen";
import type { ReviewCall, ReviewCallDetail } from "@/api/types.gen";
import { panelState, type PanelState } from "@/lib/panel-state";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

const stepLink = z.strictObject({ run: z.uuid(), detailId: z.string().regex(/^[0-9a-f]{64}$/u) });

export function useReviewCallDetail(
	{ workspaceSlug, reviewId }: { workspaceSlug: string; reviewId: string },
	calls: readonly ReviewCall[] | undefined,
) {
	const [selected, select] = useState<string>();
	const callId = calls?.find((call) => call.id === selected && call.contentState === "KEPT")?.id;
	const options = getReviewCallOptions({
		path: { workspaceSlug, reviewId, callId: callId ?? "" },
	});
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
	const key = ["review-step", workspaceSlug, callId, link] as const;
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
			const { data } = await getStep({ path, signal, throwOnError: true });
			return data;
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
