import type { ReactNode } from "react";

import { cn } from "cn";

import { definitionFor, statusToneClass } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import {
	Accordion,
	AccordionContent,
	AccordionItem,
	AccordionTrigger,
} from "@/components/ui/accordion";
import { countOf } from "@/lib/text";

import {
	type CountedQuestion,
	type OwnQuestion,
	PARTLY_MET_COUNTS_HALF,
	QUESTION_CHANGE_DEFS,
	QUESTION_STATUS_DEFS,
} from "./question-status";

type AnyQuestion = OwnQuestion | CountedQuestion;

export interface QuestionListProps {
	/**
	 * Own questions show the reader's status and change. Counted questions, of everyone, show how
	 * many Checks answered. The shape of the data decides, so a list cannot mix them.
	 */
	questions: readonly OwnQuestion[] | readonly CountedQuestion[];
	/** The Checks of one question, by its key. They mount when the reader unfolds it. */
	renderChecks: (key: string) => ReactNode;
	/** The level of each question's heading, one below the heading that the list stands under. */
	headingLevel?: 3 | 4;
}

/** What a question shows at the end of its line before the reader unfolds it. */
function QuestionMarks({ question }: { question: AnyQuestion }) {
	if (question.status === undefined) {
		return (
			<span className="text-xs font-normal whitespace-nowrap text-muted-foreground">
				{countOf(question.checks, "Check", "Checks")}
			</span>
		);
	}
	const change =
		question.change === undefined
			? undefined
			: definitionFor(QUESTION_CHANGE_DEFS, question.change);
	return (
		<>
			{change !== undefined && (
				<span
					className={cn(
						"inline-flex items-center gap-1 text-xs font-normal whitespace-nowrap",
						statusToneClass(change.badgeVariant),
					)}
				>
					<change.icon aria-hidden className="size-3.5 shrink-0" />
					{change.label}
				</span>
			)}
			<StatusBadge def={definitionFor(QUESTION_STATUS_DEFS, question.status)} />
		</>
	);
}

/** What the marks of an own question mean, in the unfolded part, above its Checks. */
function explanationOf(question: AnyQuestion) {
	if (question.status === undefined) {
		return;
	}
	return [
		definitionFor(QUESTION_STATUS_DEFS, question.status).description,
		question.status !== "NOT_ENOUGH_YET" && PARTLY_MET_COUNTS_HALF,
		question.change !== undefined &&
			definitionFor(QUESTION_CHANGE_DEFS, question.change).description,
	]
		.filter((sentence) => sentence !== false)
		.join(" ");
}

/**
 * The questions that say something about one competency or practice, side by side. Each one keeps
 * its own status and unfolds to its Checks. Nothing is added up over them, because answers to
 * different questions do not compare.
 */
export function QuestionList({ questions, renderChecks, headingLevel = 3 }: QuestionListProps) {
	return (
		<Accordion multiple>
			{questions.map((question) => {
				const explanation = explanationOf(question);
				return (
					<AccordionItem key={question.key} value={question.key}>
						<AccordionTrigger headingLevel={headingLevel}>
							<span className="flex min-w-0 flex-1 flex-wrap items-center justify-between gap-x-3 gap-y-1.5">
								<span className="min-w-0 grow basis-64">{question.question}</span>
								<span className="flex flex-wrap items-center gap-x-3 gap-y-1.5">
									<QuestionMarks question={question} />
								</span>
							</span>
						</AccordionTrigger>
						<AccordionContent className="flex flex-col gap-3">
							{explanation !== undefined && <p className="text-muted-foreground">{explanation}</p>}
							{renderChecks(question.key)}
						</AccordionContent>
					</AccordionItem>
				);
			})}
		</Accordion>
	);
}
