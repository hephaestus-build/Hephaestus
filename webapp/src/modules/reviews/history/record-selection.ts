import type { RecordRef } from "@/modules/reviews/history/review-runs";
import type { ReviewSelection } from "./review-selection";

/** What Track in the menu of a row narrows the lists to. */
export function recordSelection(record: RecordRef, reviewId?: string): ReviewSelection {
	switch (record.kind) {
		case "review": {
			return { kind: "review", reviewId: record.id };
		}
		case "feedback": {
			return { kind: "feedback", feedbackId: record.id, reviewId };
		}
		case "item": {
			return { kind: "item", itemId: record.id };
		}
	}
}
