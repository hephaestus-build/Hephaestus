import type { TrialOutcome } from "@/api/types.gen";
import { outcomeLabel, trialSummary } from "./outcome-defs";

export function PracticeTestResult({ outcome }: { outcome: TrialOutcome }) {
	return (
		<>
			<p className="font-medium">{outcomeLabel(outcome.outcome, outcome.problems.length)}</p>
			<p className="whitespace-pre-wrap">{trialSummary(outcome.summary)}</p>
			<p className="whitespace-pre-wrap">{outcome.explanation}</p>
			{outcome.problems.map((problem) => (
				<div key={problem.summary}>
					<p className="font-medium">{problem.summary}</p>
					<p>{problem.explanation}</p>
					<p>{problem.nextStep}</p>
				</div>
			))}
		</>
	);
}
