import { lazyRouteComponent } from "@tanstack/react-router";
import { Suspense } from "react";
import { ReviewDetail, type ReviewDetailProps } from "@/modules/evaluation/traces/ReviewDetail";
import { selectedEvents } from "@/modules/evaluation/traces/run-trace";
import type { LiveReviewAddress } from "@/modules/reviews/runs/shared/live-review";
import type { RunTraces } from "./use-run-traces";

/** A review opens without the record of a check or step: the reader loads it by opening one. */
const LiveReviewRecordContainer = lazyRouteComponent(
	async () => import("./LiveReviewRecordContainer"),
	"LiveReviewRecordContainer",
);

interface RunDetailContainerProps extends LiveReviewAddress, Omit<ReviewDetailProps, "record"> {
	traces: RunTraces;
}

/** The open run, check or step of a review, with its stored record. */
export function RunDetailContainer({
	workspaceSlug,
	reviewId,
	own,
	traces,
	...detail
}: RunDetailContainerProps) {
	const { review, selected } = detail;
	const current = selectedEvents(traces.runs, review, selected);
	const feed = traces.feeds.find((item) => item.summary.run === current?.run);
	const check =
		selected.kind === "check" ? review.checks.find((item) => item.id === selected.id) : undefined;
	return (
		<ReviewDetail
			{...detail}
			record={
				current &&
				feed && (
					<Suspense fallback={<p role="status">Loading record…</p>}>
						<LiveReviewRecordContainer
							workspaceSlug={workspaceSlug}
							reviewId={reviewId}
							own={own}
							feed={feed}
							selected={selected}
							current={current}
							check={check}
						/>
					</Suspense>
				)
			}
		/>
	);
}
