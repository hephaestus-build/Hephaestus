import type { StatusDef } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { StatusLabel } from "@/domain/learning/StatusTooltip";

function isExceptionStatus(def: StatusDef): boolean {
	return def.badgeVariant === "destructive" || def.badgeVariant === "warning";
}

/**
 * A record's status on a level: a badge when it is an exception, otherwise its icon and words as
 * plain text, so the badges that remain are the ones to look at.
 */
export function ReviewStatusMark({ def }: { def: StatusDef }) {
	return isExceptionStatus(def) ? <StatusBadge def={def} /> : <StatusLabel def={def} />;
}
