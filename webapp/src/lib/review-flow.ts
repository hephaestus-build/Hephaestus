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
export function longerThanUsual(since: Date, asOf: Date, high?: number) {
	return high != null && asOf.getTime() - since.getTime() > high * 1000;
}
export function stageTime(value: number) {
	const seconds = Math.round(value);
	if (seconds >= 60 && seconds < 600 && seconds % 60 !== 0) {
		return `${Math.floor(seconds / 60)} min ${seconds % 60} s`;
	}
	return durationText(seconds);
}

export const reviewHoldReasons: Record<string, string> = {
	MODEL_UNAVAILABLE: "Review model unavailable",
	REVIEW_MODEL_UNBOUND: "No review model assigned",
	BUDGET_EXHAUSTED: "Review budget exhausted",
	PRACTICES_DISABLED: "Automatic reviews paused",
	WORKSPACE_INACTIVE: "Workspace inactive",
	SANDBOX_ROOM: "Waiting for a sandbox",
	MODEL_POOL: "Waiting for a model",
	SOURCE: "Waiting for the source",
	SOURCE_PAUSED: "Source paused",
	BUDGET: "Waiting for budget",
};
