import { ArrowRightIcon } from "lucide-react";
import type { ReactNode, Ref } from "react";

import { Section } from "@/components/patterns/page/Section";
import { InlineLink } from "@/components/ui/inline-link";
import { formatNumber } from "@/lib/numbers";
import { countOf } from "@/lib/text";

import type { ScopedEvidence } from "./question-status";
import { QuestionList } from "./QuestionList";

export type EntryEvidenceProps = ScopedEvidence & {
	/** The Checks of one question, by its key. They mount when the reader unfolds it. */
	renderChecks: (key: string) => ReactNode;
	/** The Findings that name what the level shows: how many, and the list of them. */
	findings: { count: number; list: ReactNode };
};

const NO_QUESTIONS = {
	me: "A question shows here after a review asks it about your work.",
	everyone: "A question shows here after a review asks it.",
};

/**
 * What Reviews say about one competency, one practice, or the questions that name neither: the
 * questions, each with its Checks, and then the Findings. For the reader's own work, one line
 * leads to their open feedback cards about it.
 */
export function EntryEvidence({
	scope,
	questions,
	feedback,
	renderChecks,
	findings,
	questionsRef,
}: EntryEvidenceProps & {
	/** The heading of the questions, as a place for focus after a failed read loads. */
	questionsRef?: Ref<HTMLHeadingElement>;
}) {
	return (
		<>
			{feedback !== undefined && feedback.open > 0 && (
				<p className="text-sm">
					<InlineLink render={feedback.link} tone="action">
						{countOf(feedback.open, "open feedback card", "open feedback cards")}
						<ArrowRightIcon aria-hidden className="size-3.5 shrink-0 rtl:rotate-180" />
					</InlineLink>
				</p>
			)}
			<Section title="Questions" headingRef={questionsRef}>
				{questions.length === 0 ? (
					<p className="text-sm text-muted-foreground">{NO_QUESTIONS[scope]}</p>
				) : (
					<QuestionList questions={questions} renderChecks={renderChecks} />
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
