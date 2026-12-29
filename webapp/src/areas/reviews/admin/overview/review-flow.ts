import type { ReviewQueue } from "@/api/types.gen";
import { durationText } from "@/lib/dates";

export const labels: Record<string, string> = {
	WAITING: "Waiting",
	PREPARING: "Preparing work",
	REVIEW: "Reviewing",
	FEEDBACK: "Preparing feedback",
};
export function elapsedTime(since: Date, asOf: Date) {
	const seconds = Math.max(0, Math.floor((asOf.getTime() - since.getTime()) / 1000));
	return stageTime(seconds);
}
export function stageTime(value: number) {
	const seconds = Math.round(value);
	if (seconds >= 60 && seconds < 600 && seconds % 60 !== 0) {
		return `${Math.floor(seconds / 60)} min ${seconds % 60} s`;
	}
	return durationText(seconds);
}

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
