import type { ItemTestResult } from "@/api/types.gen";
import { PracticeTestResult } from "@/modules/evaluation/runs/PracticeTestResult";

export interface TrialResultProps {
	practiceName?: string;
	trial: Pick<ItemTestResult, "outcome" | "outcomeRemoved" | "withheldReason">;
}

/** The answer of one practice test. Nothing while the test has none, or its reader may not see it. */
export function TrialResult({ practiceName, trial }: TrialResultProps) {
	if (!trial.outcome || trial.outcomeRemoved || trial.withheldReason !== undefined) {
		return null;
	}
	return (
		<>
			<p className="font-medium">{practiceName}</p>
			<PracticeTestResult outcome={trial.outcome} />
		</>
	);
}
