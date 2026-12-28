import { ArrowRightIcon } from "lucide-react";
import type { WorkspaceRunDay } from "@/api/types.gen";
import type { OutcomeSlot } from "@/areas/reviews/admin/practice-reviews/review-outcomes";
import { OWN_REVIEW_STATUS_DEFS as statuses } from "@/components/practice-vocabulary/review-status-defs";

const defs = [
	["QUEUED", statuses.QUEUED, "waiting"],
	["LEASED", statuses.RUNNING, "running"],
	["COMPLETED", statuses.COMPLETE, "completed"],
	[
		"HANDED_OFF",
		{ ...statuses.PARTIAL, icon: ArrowRightIcon, badgeVariant: "secondary" },
		"continued in another run",
	],
	["CANCELLED", statuses.CANCELLED, "cancelled"],
	["FAILED", statuses.FAILED, "failed"],
	["ATTEMPTS_EXHAUSTED", statuses.FAILED, "failed after retries"],
	["NOT_STARTED", statuses.FAILED, "waited too long"],
	["DEADLINE", statuses.FAILED, "timed out"],
	["AUTHORITY_CHANGED", statuses.CANCELLED, "stopped after access changed"],
] as const;

export function runStopLabel(reason?: string) {
	return defs.find(([key]) => key === reason)?.[2] ?? "Reason unavailable";
}

export function runSlots(rows: WorkspaceRunDay[], replies = false): OutcomeSlot[] {
	const completed = rows
		.filter((day) => day.outcome === "COMPLETED")
		.reduce((n, r) => n + r.amount, 0);
	const answer = completed === 1 ? "answer" : "answers";
	return defs.map(([key, def, word]) => ({
		key: key === "LEASED" ? "RUNNING" : key,
		def,
		label: replies && key === "COMPLETED" ? answer : word,
		count: rows
			.filter((day) => (day.outcome ?? day.state) === key)
			.reduce((n, r) => n + r.amount, 0),
	}));
}
