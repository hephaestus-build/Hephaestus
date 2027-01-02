import type { ListReviewsData } from "@/api/types.gen";

/**
 * The Reviews list's `queueState`: the reviews whose job stands so in the queue now, split as the
 * queue counts its figures, so a figure opens exactly the reviews it counts.
 */
export const QUEUE_STATES = ["WAITING", "RUNNING"] as const satisfies readonly NonNullable<
	NonNullable<ListReviewsData["query"]>["queueState"]
>[];

export type QueueState = (typeof QUEUE_STATES)[number];

/** Each queue state as the queue card says it, for the filter's pill. */
export const QUEUE_STATE_LABELS: Record<QueueState, string> = {
	WAITING: "Waiting",
	RUNNING: "Running",
};
