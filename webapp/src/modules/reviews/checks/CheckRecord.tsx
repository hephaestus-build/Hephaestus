import type { ReactNode } from "react";

import type { CheckResult } from "@/domain/reviews/check-answer";
import { CheckAnswer } from "./CheckAnswer";
import { type Responsible, ResponsiblePeople } from "./SubjectChecks";

export interface CheckRecordProps {
	/** The question that the Check answers. */
	question: string;
	/** Only where this question names other people than the subject that the Check stands under does. */
	responsible?: Responsible;
	/** When the Check was recorded, as a rendered time. Absent where the page gives the time of its review. */
	time?: ReactNode;
	/** What the workspace wants to see, where the answer falls short of it. */
	expectation?: string;
	result: CheckResult;
	/** How a measurement was taken. */
	method?: string;
	/** Why this answer, in the words of the Check. */
	explanation?: ReactNode;
	/** The Findings that explain the answer, each named in a line. They stand in full before the Checks. */
	findings?: ReactNode;
	/** The one quiet action of the reader, beside the answer (`DisputeRecord`). */
	action?: ReactNode;
	/** What was said against the Check, and the form while the reader writes (`DisputeRecord`). */
	dispute?: ReactNode;
	/** The id of the heading, for an action that the question describes. */
	headingId?: string;
	/** One step below the heading of the subject that the Check stands under. */
	headingLevel?: 4 | 5;
}

/**
 * One Check of a subject (`SubjectChecks`): the question, then the answer and why. A chosen option
 * needs no Finding.
 */
export function CheckRecord({
	question,
	responsible,
	time,
	expectation,
	result,
	method,
	explanation,
	findings,
	action,
	dispute,
	headingId,
	headingLevel = 4,
}: CheckRecordProps) {
	const Heading = `h${headingLevel}` as const;
	return (
		<section className="flex min-w-0 flex-col gap-2 p-4">
			{(responsible !== undefined || time !== undefined) && (
				<div className="flex flex-wrap items-center justify-between gap-x-3 gap-y-1">
					{responsible !== undefined && <ResponsiblePeople {...responsible} />}
					<span className="shrink-0 text-xs text-muted-foreground">{time}</span>
				</div>
			)}
			<Heading id={headingId} className="text-sm font-medium wrap-anywhere">
				{question}
			</Heading>
			<div className="flex flex-wrap items-start justify-between gap-x-3 gap-y-1">
				<CheckAnswer result={result} method={method} />
				{action}
			</div>
			{expectation !== undefined && (
				<p className="text-xs wrap-anywhere text-muted-foreground">Expected: {expectation}</p>
			)}
			{explanation !== undefined && <div className="text-sm">{explanation}</div>}
			{findings}
			{dispute}
		</section>
	);
}
