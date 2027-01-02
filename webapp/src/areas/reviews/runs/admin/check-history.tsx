import type { ReviewCheckDetail } from "@/api/types.gen";
import { CHECK_MARK_DEFS } from "@/areas/reviews/vocabulary/check-mark-defs";
import { definitionFor } from "@/components/patterns/status/status-def";
import { hasText } from "@/lib/text";
import type { SheetEvent } from "./RecordSheet";
import { ReviewActor } from "./ReviewActor";

export function resultHistory(check: ReviewCheckDetail): SheetEvent[] {
	const events: SheetEvent[] = [{ key: "recorded", at: check.recordedAt, title: "Recorded" }];
	for (const mark of check.marks) {
		events.push({
			key: mark.id,
			at: mark.createdAt,
			title: definitionFor(CHECK_MARK_DEFS, mark.kind).label,
			by: <ReviewActor account={mark.createdBy} />,
			detail: `Reason: “${mark.reason}”`,
		});
		if (mark.removedAt !== null) {
			events.push({
				key: `${mark.id}-removed`,
				at: mark.removedAt,
				title: "Mark removed",
				by: <ReviewActor account={mark.removedBy} />,
				detail: hasText(mark.removalReason) ? `Reason: “${mark.removalReason}”` : undefined,
			});
		}
	}
	return events;
}
