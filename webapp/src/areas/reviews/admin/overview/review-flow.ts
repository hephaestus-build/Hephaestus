import type { ReviewQueue } from "@/api/types.gen";

export function longerThanUsual(since: Date, asOf?: Date, high?: number) {
	return high != null && asOf != null && asOf.getTime() - since.getTime() > high * 1000;
}

export function oldestWaiting(queue: ReviewQueue) {
	return queue.head.find(
		(item) =>
			item.status === "QUEUED" &&
			!item.heldForBudget &&
			item.operation !== "CALIBRATION" &&
			item.since.getTime() === queue.oldestWaitingSince?.getTime(),
	);
}

export function nextReview(queue: ReviewQueue) {
	return queue.profile?.next.find((item) => item.operation !== "CALIBRATION");
}
