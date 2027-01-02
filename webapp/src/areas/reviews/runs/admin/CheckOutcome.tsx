import type { ReviewCheck } from "@/api/types.gen";
import { StatusLabel } from "@/domain/learning/StatusTooltip";
import { checkOutcomeDef } from "@/domain/reviews/outcome-defs";
import { resultSeverity } from "@/domain/reviews/severity-defs";

interface CheckOutcomeProps {
	check: Pick<ReviewCheck, "outcome" | "severity">;
	/** How many problems the check names; omitted where they are not known. */
	problems?: number;
}

export function CheckOutcome({ check, problems }: CheckOutcomeProps) {
	const severity = resultSeverity(check);
	return (
		<span className="flex flex-wrap items-center gap-x-3 gap-y-1.5">
			<StatusLabel def={checkOutcomeDef(check.outcome, problems)} />
			{severity && <StatusLabel def={severity} />}
		</span>
	);
}
