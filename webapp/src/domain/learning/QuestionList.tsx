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
	distinctQuestions,
	type OwnQuestion,
	PARTLY_MET_COUNTS_HALF,
	QUESTION_CHANGE_DEFS,
	QUESTION_STATUS_DEFS,
	type Reader,
	readerKey,
} from "./question-status";

/**
 * The scope decides what a row shows, and not the fields that a question happens to carry. Own
 * questions show the reader's status and change. Counted questions, of everyone, show how many
 * Checks answered.
 */
export type QuestionListProps = (
	| { scope: "me"; questions: readonly OwnQuestion[] }
	| { scope: "everyone"; questions: readonly CountedQuestion[] }
) & {
	reader: Reader;
	/** The Checks of one question, by its key. They mount when the reader unfolds it. */
	renderChecks: (key: string) => ReactNode;
	/** The level of each question's heading, one below the heading that the list stands under. */
	headingLevel?: 3 | 4;
};

interface Row {
	key: string;
	question: string;
	/** What the question shows at the end of its line before the reader unfolds it. */
	marks: ReactNode;
	/** What the marks mean, in the unfolded part, above the Checks. */
	explanation?: string;
}

function ownRow({ key, question, status, change }: OwnQuestion): Row {
	const changed = change === undefined ? undefined : definitionFor(QUESTION_CHANGE_DEFS, change);
	const state = definitionFor(QUESTION_STATUS_DEFS, status);
	return {
		key,
		question,
		marks: (
			<>
				{changed !== undefined && (
					<span
						className={cn(
							"inline-flex items-center gap-1 text-xs font-normal whitespace-nowrap",
							statusToneClass(changed.badgeVariant),
						)}
					>
						<changed.icon aria-hidden className="size-3.5 shrink-0" />
						{changed.label}
					</span>
				)}
				<StatusBadge def={state} />
			</>
		),
		explanation: [
			state.description,
			status !== "NOT_ENOUGH_YET" && PARTLY_MET_COUNTS_HALF,
			changed?.description,
		]
			.filter((sentence) => sentence !== false && sentence !== undefined)
			.join(" "),
	};
}

/** It reads the three fields of a counted question and nothing else that the object may carry. */
function countedRow({ key, question, checks }: CountedQuestion): Row {
	return {
		key,
		question,
		marks: (
			<span className="text-xs font-normal whitespace-nowrap text-muted-foreground">
				{countOf(checks, "Check", "Checks")}
			</span>
		),
	};
}

/**
 * The questions that say something about one competency or practice, side by side. Each one keeps
 * its own status and unfolds to its Checks. Nothing is added up over them, because answers to
 * different questions do not compare. A question that comes twice shows once.
 */
export function QuestionList(props: QuestionListProps) {
	const { reader, renderChecks, headingLevel = 3 } = props;
	const rows =
		props.scope === "me"
			? distinctQuestions(props.questions).map(ownRow)
			: distinctQuestions(props.questions).map(countedRow);
	return (
		<Accordion key={readerKey(props.scope, reader)} multiple>
			{rows.map(({ key, question, marks, explanation }) => (
				<AccordionItem key={key} value={key}>
					<AccordionTrigger headingLevel={headingLevel}>
						<span className="flex min-w-0 flex-1 flex-wrap items-center justify-between gap-x-3 gap-y-1.5">
							<span className="min-w-0 grow basis-64">{question}</span>
							<span className="flex flex-wrap items-center gap-x-3 gap-y-1.5">{marks}</span>
						</span>
					</AccordionTrigger>
					<AccordionContent className="flex flex-col gap-3">
						{explanation !== undefined && <p className="text-muted-foreground">{explanation}</p>}
						{renderChecks(key)}
					</AccordionContent>
				</AccordionItem>
			))}
		</Accordion>
	);
}
