import type { ReactNode } from "react";

import { Section } from "@/components/patterns/page/Section";
import { formatNumber } from "@/lib/numbers";

import type { EvidenceScope, QuestionEvidence } from "./question-status";
import { QuestionList } from "./QuestionList";

export interface EntryEvidenceProps {
	scope: EvidenceScope;
	questions: readonly QuestionEvidence[];
	/** The Checks of one question. They mount when the reader unfolds it. */
	renderChecks: (question: QuestionEvidence) => ReactNode;
	/** The Findings that name what the level shows: how many, and the list of them. */
	findings: { count: number; list: ReactNode };
}

const NO_QUESTIONS = {
	me: "A question shows here after a review asks it about your work.",
	everyone: "A question shows here after a review asks it.",
};

/**
 * What Reviews say about one competency, one practice, or the questions that name neither: the
 * questions, each with its Checks, and then the Findings.
 */
export function EntryEvidence({ scope, questions, renderChecks, findings }: EntryEvidenceProps) {
	return (
		<>
			<Section title="Questions">
				{questions.length === 0 ? (
					<p className="text-sm text-muted-foreground">{NO_QUESTIONS[scope]}</p>
				) : (
					<QuestionList scope={scope} questions={questions} renderChecks={renderChecks} />
				)}
			</Section>
			<Section
				title={findings.count === 0 ? "Findings" : `Findings (${formatNumber(findings.count)})`}
			>
				{findings.count === 0 ? (
					<p className="text-sm text-muted-foreground">No Findings yet.</p>
				) : (
					findings.list
				)}
			</Section>
		</>
	);
}
