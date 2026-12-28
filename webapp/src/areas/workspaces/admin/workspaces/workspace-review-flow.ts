import type { ServerWorkspaceFlow } from "@/api/types.gen";
import { asDate } from "@/lib/dates";

const DAY = 86_400_000;

// Include today, which is partial. The server also returns one older UTC day.
function startOfWindow(asOf: Date) {
	return Date.UTC(asOf.getUTCFullYear(), asOf.getUTCMonth(), asOf.getUTCDate() - 29);
}

export function reviewHistory(flow: ServerWorkspaceFlow, asOf: Date) {
	const start = startOfWindow(asOf);
	const byDay = new Map(flow.days.map((day) => [day.start.getTime(), day]));
	const days = Array.from({ length: 30 }, (_, index) => {
		const date = start + index * DAY;
		const day = byDay.get(date);
		return {
			date: new Date(date),
			requested: day?.requested ?? 0,
			completed: day?.completed ?? 0,
			failed: day?.failed ?? 0,
		};
	});
	const requested = days.reduce((sum, day) => sum + day.requested, 0);
	const failed = days.reduce((sum, day) => sum + day.failed, 0);
	// The requests and outcomes in a day can belong to different reviews.
	const outcomes = days.reduce((sum, day) => sum + day.completed, failed);
	return { flow, asOf, start: new Date(start), days, requested, failed, outcomes };
}

export const REVIEW_FILTERS = [
	"failed",
	"stuck",
	"model",
	"budget",
	"silent",
	"unassigned",
] as const;

export function matchesReviewFilter(
	flow: ServerWorkspaceFlow,
	asOf: Date,
	filter: (typeof REVIEW_FILTERS)[number],
) {
	if (filter === "failed") {
		return flow.hours.some((hour) => hour.failed > 0);
	}
	if (filter === "unassigned") {
		return !flow.reviewModelAssigned;
	}
	if (filter === "silent") {
		const last = asDate(flow.lastRequestAt);
		return flow.lastRequestAt == null || (last != null && last.getTime() < startOfWindow(asOf));
	}
	return flow.holds.some(({ amount, cause }) => {
		if (amount <= 0) {
			return false;
		}
		if (filter === "model") {
			return cause === "REVIEW_MODEL_UNBOUND" || cause === "MODEL_UNAVAILABLE";
		}
		return filter === "stuck" || cause === "BUDGET_EXHAUSTED";
	});
}
