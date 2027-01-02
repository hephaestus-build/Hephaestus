import { StatusBadge } from "@/components/patterns/status/StatusBadge";

import { type CheckResult, inconclusiveReason, resultDef } from "@/domain/reviews/check-answer";

export interface CheckAnswerProps {
	result: CheckResult;
	/** How a measurement was taken, said below the value. */
	method?: string;
}

/**
 * What one Check says, in the form of its criterion: a decision, a level of a rubric, a category or a
 * measured value. "Does not apply" and "Could not determine" are drawn as outlines, apart from every
 * answer, with the reason.
 */
export function CheckAnswer({ result, method }: CheckAnswerProps) {
	const note = result.status === "INCONCLUSIVE" ? inconclusiveReason(result.reason) : method;
	return (
		<div className="flex min-w-0 flex-col items-start gap-1">
			<StatusBadge def={resultDef(result)} wrap />
			{note !== undefined && <p className="text-xs text-muted-foreground">{note}</p>}
		</div>
	);
}
