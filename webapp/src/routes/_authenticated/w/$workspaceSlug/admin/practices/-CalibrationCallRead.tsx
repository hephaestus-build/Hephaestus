import { useQuery } from "@tanstack/react-query";
import { useState } from "react";

import { listReviewCallsOptions } from "@/api/@tanstack/react-query.gen";
import { CalibrationCalls } from "@/areas/reviews/admin/practice-reviews/CalibrationCalls";
import { useReviewCallDetail } from "@/areas/reviews/hooks/use-review-call-detail";
import { panelState } from "@/lib/panel-state";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export function CalibrationCallRead({
	path,
}: {
	path: { workspaceSlug: string; reviewId: string };
}) {
	const [open, setOpen] = useState(false);
	const options = listReviewCallsOptions({ path });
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
	return (
		<CalibrationCalls
			open={open}
			onOpenChange={(next) => {
				setOpen(next);
				if (!next) {
					detail.onSelect(undefined);
				}
			}}
			state={state}
			detail={detail}
		/>
	);
}
