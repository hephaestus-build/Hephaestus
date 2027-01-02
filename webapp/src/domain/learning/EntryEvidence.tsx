import { ArrowRightIcon } from "lucide-react";
import { Fragment, type ReactElement, type ReactNode, type Ref } from "react";

import { Section } from "@/components/patterns/page/Section";
import { InlineLink } from "@/components/ui/inline-link";
import { formatNumber } from "@/lib/numbers";
import { countOf } from "@/lib/text";

import { OutcomeEvidenceList } from "./CompetencyEvidence";
import {
	countQuestionStatuses,
	distinctQuestions,
	readerKey,
	type ScopedEvidence,
} from "./question-status";
import { QuestionList } from "./QuestionList";
import { QuestionStatusSummary } from "./QuestionStatusSummary";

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
export function EntryEvidence(
	props: EntryEvidenceProps & {
		/** The heading of the questions, as a place for focus after a failed read loads. */
		questionsRef?: Ref<HTMLHeadingElement>;
	},
) {
	const { reader, renderChecks, findings, questionsRef } = props;
	// The scope decides, and not the presence of a field: a page of everyone never leads to cards.
	const feedback = props.scope === "me" ? props.feedback : undefined;
	return (
		<Fragment key={readerKey(props.scope, reader)}>
			{feedback !== undefined && feedback.open > 0 && (
				<p className="text-sm">
					<InlineLink render={feedback.link} tone="action">
						{countOf(feedback.open, "open feedback card", "open feedback cards")}
						<ArrowRightIcon aria-hidden className="size-3.5 shrink-0 rtl:rotate-180" />
					</InlineLink>
				</p>
			)}
			<Section title="Questions" headingRef={questionsRef}>
				{props.questions.length === 0 && (
					<p className="text-sm text-muted-foreground">{NO_QUESTIONS[props.scope]}</p>
				)}
				{props.questions.length > 0 && props.scope === "me" && (
					<QuestionList
						scope="me"
						reader={reader}
						questions={props.questions}
						renderChecks={renderChecks}
					/>
				)}
				{props.questions.length > 0 && props.scope === "everyone" && (
					<QuestionList
						scope="everyone"
						reader={reader}
						questions={props.questions}
						renderChecks={renderChecks}
					/>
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
		</Fragment>
	);
}

/** What Reviews say about one entry of Learning, in the parts that the level of the entry places. */
export function entryEvidenceParts(
	evidence: EntryEvidenceProps,
	entryLink: (key: string) => ReactElement,
) {
	// The counts are the reader's own. One question is its own summary, in its row.
	const counted = evidence.scope === "me" ? distinctQuestions(evidence.questions) : [];
	const place = "w-full sm:w-auto";
	return {
		outcomes:
			evidence.outcomes !== undefined && evidence.outcomes.length > 0 ? (
				<OutcomeEvidenceList evidence={evidence} entryLink={entryLink} />
			) : undefined,
		evidence: {
			found: evidence.questions.length > 0 || evidence.findings.count > 0,
			counts:
				counted.length > 1 ? (
					<QuestionStatusSummary
						label={countOf(counted.length, "question", "questions")}
						counts={countQuestionStatuses(counted)}
						className={place}
					/>
				) : undefined,
			loadingCounts:
				evidence.scope === "me" ? (
					<QuestionStatusSummary label="" counts={{}} loading className={place} />
				) : undefined,
			body: (headingRef?: Ref<HTMLHeadingElement>) => (
				<EntryEvidence {...evidence} questionsRef={headingRef} />
			),
		},
	};
}
