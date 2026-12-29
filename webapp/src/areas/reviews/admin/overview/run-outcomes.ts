import type { WorkspaceRunDay } from "@/api/types.gen";
import type { LaneTone } from "@/components/patterns/metrics/DayLanes";

const outcomes = [
	["COMPLETED", "completed", "ink"],
	["HANDED_OFF", "continued in another run", "partial"],
	["CANCELLED", "canceled", "inactive"],
	["AUTHORITY_CHANGED", "stopped after access changed", "stopped"],
	["FAILED", "failed", "failure"],
	["ATTEMPTS_EXHAUSTED", "failed after retries", "retries"],
	["NOT_STARTED", "waited too long", "attention"],
	["DEADLINE", "timed out", "timeout"],
	["LEASED", "running", "active"],
	["QUEUED", "waiting", "quiet"],
] as const satisfies readonly (readonly [string, string, LaneTone])[];

/** A run has a state until it ends, then its outcome explains how it ended. */
export function runSlots(rows: readonly WorkspaceRunDay[]) {
	const counts = new Map<string, number>();
	for (const { outcome, state, amount } of rows) {
		const key = outcome ?? state;
		counts.set(key, (counts.get(key) ?? 0) + amount);
	}
	return outcomes.flatMap(([key, label, tone]) => {
		const count = counts.get(key) ?? 0;
		return count > 0 ? [{ key, label, tone, count }] : [];
	});
}
