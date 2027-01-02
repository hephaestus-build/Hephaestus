import type { ReviewRef, ReviewCheckCounts } from "@/api/types.gen";
import { definitionFor, type StatusDef } from "@/components/patterns/status/status-def";
import {
	CHECK_COUNT_DEFS,
	CHECK_COUNTS,
	type CheckCount,
} from "@/modules/reviews/runs/check-count-defs";

/** What a review saw of the reader's work: its status and how its Checks came out. */
export interface ReviewSaw {
	status: ReviewRef["status"];
	checks: ReviewCheckCounts;
}

/** "8 checks": the lead of the cell, in digits like the counts after it. */
export function checksLabel(saw: ReviewSaw): string {
	let n = 0;
	for (const key of CHECK_COUNTS) {
		n += saw.checks[key];
	}
	if (n === 0) {
		return saw.status === "QUEUED" || saw.status === "RUNNING" ? "No checks yet" : "No checks";
	}
	return `${n} ${n === 1 ? "check" : "checks"}`;
}

/** Each kind of answer that the review recorded, with its count: "5 met", "2 not met". One with none is left out. */
export function checkCounts(
	checks: ReviewCheckCounts,
): { key: CheckCount; def: StatusDef; text: string }[] {
	return CHECK_COUNTS.filter((key) => checks[key] > 0).map((key) => {
		const def = definitionFor(CHECK_COUNT_DEFS, key);
		return { key, def, text: `${checks[key]} ${def.label.toLowerCase()}` };
	});
}
