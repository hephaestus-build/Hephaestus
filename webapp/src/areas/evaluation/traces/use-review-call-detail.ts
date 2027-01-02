import { useState } from "react";
import { z } from "zod";

import { getEvaluationTraceCallOptions, getStepOptions } from "@/api/@tanstack/react-query.gen";
import type { ReviewCall, ReviewCallDetail } from "@/api/types.gen";
import type { PanelState } from "@/lib/panel-state";
import { useEvidenceRead } from "@/runtime/tanstack-query/use-evidence-read";

const stepLink = z.strictObject({ run: z.uuid(), detailId: z.string().regex(/^[0-9a-f]{64}$/u) });

export function useReviewCallDetail(
	{ workspaceSlug, reviewId }: { workspaceSlug: string; reviewId: string },
	calls: readonly ReviewCall[] | undefined,
) {
	const [selected, select] = useState<string>();
	const callId = calls?.find((call) => call.id === selected && call.contentState === "KEPT")?.id;
	const query = useEvidenceRead({
		...getEvaluationTraceCallOptions({ path: { workspaceSlug, reviewId, callId: callId ?? "" } }),
		enabled: callId !== undefined,
		refetchInterval: 15_000,
	});
	const call = query.status === "ready" && query.data.id === callId ? query.data : undefined;
	const link = call?.contentState === "KEPT" ? stepLink.safeParse(call.answer).data : undefined;
	const step = useEvidenceRead({
		...getStepOptions({
			path: { workspaceSlug, run: link?.run ?? "", path: link?.detailId ?? "" },
		}),
		enabled: link !== undefined,
		refetchInterval: 15_000,
	});
	let state: PanelState<{ call: ReviewCallDetail; record?: string | null }>;
	if (query.status !== "ready") {
		state = query;
	} else if (call === undefined) {
		state = { status: "loading" };
	} else if (link === undefined) {
		state = { status: "ready", call };
	} else if (step.status === "ready") {
		state = {
			status: "ready",
			call,
			record: step.data.state === "available" ? step.data.value : null,
		};
	} else {
		state = step;
	}
	return { selected: callId, onSelect: select, state };
}
