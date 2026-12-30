import type { TrialOutcome } from "@/api/types.gen";
import { NotReadNote } from "@/components/practice-vocabulary/NotReadNote";
import { outcomeLabel, trialSummary } from "@/components/practice-vocabulary/outcome-defs";
import { TrialEvidence } from "@/integrations/citations/CitationEvidence";

export function PracticeTestResult({ outcome, title }: { outcome: TrialOutcome; title?: string }) {
	return (
		<>
			<p className="font-medium">
				{title !== undefined && <>{title} · </>}
				{outcomeLabel(outcome.outcome, outcome.problems.length)}
			</p>
			<p className="whitespace-pre-wrap">{trialSummary(outcome.summary)}</p>
			<NotReadNote notRead={outcome.notRead ?? null} />
			<p className="whitespace-pre-wrap">{outcome.explanation}</p>
			<TrialEvidence citations={outcome.citations} />
			{outcome.problems.map((problem) => (
				<div key={problem.summary}>
					<p className="font-medium">{problem.summary}</p>
					<p>{problem.explanation}</p>
					<p>{problem.nextStep}</p>
					<TrialEvidence citations={problem.citations} />
				</div>
			))}
		</>
	);
}
