import type { ReactElement, ReactNode } from "react";

import { countOf } from "@/lib/text";

import { CompetencyList, type CompetencyListProps, OutcomeList } from "./CompetencyList";
import {
	type CountedQuestion,
	countQuestionStatuses,
	distinctQuestions,
	type OutcomeEvidence,
	type OwnQuestion,
	type Reader,
	readerKey,
	type ScopedEvidence,
} from "./question-status";
import { QuestionStatusCountList } from "./QuestionStatusCountList";
import { QuestionStatusRing } from "./QuestionStatusRing";

/** A competency with the questions that say something about it, also those of its learning outcomes. */
export interface CompetencyEvidence<Question> extends OutcomeEvidence<Question> {
	summary: string;
	icon: string | null;
	color: string | null;
	/** What exactly someone learns in it. A learning outcome can stand under two competencies. */
	outcomes: readonly OutcomeEvidence<Question>[];
}

interface ScopedCompetencies<Scope, Question> {
	scope: Scope;
	/** In the order of the workspace. */
	competencies: readonly CompetencyEvidence<Question>[];
	/**
	 * The questions that name no competency, and the link that opens them, without its text. They
	 * get a row of their own at the end.
	 */
	other?: { questions: readonly Question[]; link: ReactElement };
}

/**
 * The data has one of two shapes. `me` is the reader's own work, with a status on each question.
 * `everyone` has counts of Checks and no field for a status.
 */
export type CompetencyEvidenceListProps = (
	| ScopedCompetencies<"me", OwnQuestion>
	| ScopedCompetencies<"everyone", CountedQuestion>
) & { reader: Reader } & Pick<CompetencyListProps, "entryLink" | "open" | "state" | "retryRef">;

const EMPTY = {
	me: "A workspace admin adds competencies on Learning. After reviews of your work, each one shows the questions that it was asked.",
	everyone:
		"A workspace admin adds competencies on Learning. After reviews in this workspace, each one shows the questions that were asked.",
};

/** What a row shows for its questions. Only the row of a competency has room for the ring. */
type EvidenceOf<Question> = (
	questions: readonly Question[],
	options?: { ring: boolean },
) => ReactElement;

const ownStatuses: EvidenceOf<OwnQuestion> = (questions, options) => {
	const counts = countQuestionStatuses(questions);
	return (
		<>
			<QuestionStatusCountList
				counts={counts}
				size="sm"
				aria-label="Questions by status"
				className="sm:justify-end"
			/>
			{options?.ring === true && (
				<QuestionStatusRing counts={counts} size="sm" className="max-sm:hidden" />
			)}
		</>
	);
};

const checkCounts: EvidenceOf<CountedQuestion> = (questions) => {
	const distinct = distinctQuestions(questions);
	const checks = distinct.reduce((sum, question) => sum + question.checks, 0);
	return (
		<span className="text-xs text-muted-foreground">
			{countOf(checks, "Check", "Checks")} on {countOf(distinct.length, "question", "questions")}
		</span>
	);
};

const NO_QUESTIONS = <span className="text-xs text-muted-foreground">No questions yet</span>;

function listedOutcomes<Question>(
	outcomes: readonly OutcomeEvidence<Question>[],
	evidenceOf: EvidenceOf<Question>,
	withoutQuestions: ReactNode,
) {
	return outcomes.map(({ key, name, questions }) => ({
		key,
		name,
		evidence: questions.length === 0 ? withoutQuestions : evidenceOf(questions),
	}));
}

/** The learning outcomes of one competency, in its level. */
export function OutcomeEvidenceList({
	evidence,
	entryLink,
}: { evidence: ScopedEvidence } & Pick<CompetencyListProps, "entryLink">) {
	return (
		<OutcomeList
			outcomes={
				evidence.scope === "me"
					? listedOutcomes(evidence.outcomes ?? [], ownStatuses, NO_QUESTIONS)
					: listedOutcomes(evidence.outcomes ?? [], checkCounts, NO_QUESTIONS)
			}
			entryLink={entryLink}
		/>
	);
}

function rowsOf<Question>(
	{ competencies, other }: Pick<ScopedCompetencies<unknown, Question>, "competencies" | "other">,
	evidenceOf: EvidenceOf<Question>,
): Pick<CompetencyListProps, "competencies" | "other"> {
	const evidence = (questions: readonly Question[]) =>
		questions.length === 0 ? NO_QUESTIONS : evidenceOf(questions, { ring: true });
	return {
		competencies: competencies.map(({ questions, outcomes, ...competency }) => ({
			...competency,
			evidence: evidence(questions),
			// Without a question the row stays quiet: the counts stand where there are some.
			outcomes: listedOutcomes(outcomes, evidenceOf, undefined),
		})),
		other: other && {
			name: "Other questions",
			summary: "Questions that name no competency.",
			evidence: evidence(other.questions),
			link: other.link,
		},
	};
}

/**
 * Every competency of the workspace with what Reviews say about its questions: the reader's own
 * statuses, or counts where the page shows everyone. A competency and a learning outcome have no
 * status of their own, and no mark says that somebody reached one.
 */
export function CompetencyEvidenceList(props: CompetencyEvidenceListProps) {
	const { scope, reader, entryLink, open, state, retryRef } = props;
	return (
		<CompetencyList
			key={readerKey(scope, reader)}
			{...(props.scope === "me" ? rowsOf(props, ownStatuses) : rowsOf(props, checkCounts))}
			entryLink={entryLink}
			open={open}
			emptyText={EMPTY[scope]}
			state={state}
			retryRef={retryRef}
		/>
	);
}
