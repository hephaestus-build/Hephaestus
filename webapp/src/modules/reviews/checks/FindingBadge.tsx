import { SparklesIcon } from "lucide-react";

import type { WorkFinding } from "@/api/types.gen";
import { definitionFor, type StatusDef } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { SEVERITY_DEFS } from "@/domain/reviews/severity-defs";

const STRENGTH_DEF: StatusDef = {
	label: "Strength",
	icon: SparklesIcon,
	badgeVariant: "success",
	description: "Something in this work that is done well, with the place that shows it.",
};

export type FindingBadgeProps = Pick<WorkFinding, "kind" | "severity">;

/** Whether a Finding is a strength or a problem, and how much a problem matters. */
export function FindingBadge({ kind, severity }: FindingBadgeProps) {
	if (kind === "POSITIVE") {
		return <StatusBadge def={STRENGTH_DEF} />;
	}
	return (
		<>
			{severity !== undefined && <StatusBadge def={definitionFor(SEVERITY_DEFS, severity)} />}
			<span className="text-xs text-muted-foreground">Problem</span>
		</>
	);
}
