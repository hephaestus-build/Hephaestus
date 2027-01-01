import type { ReactNode } from "react";

import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";

import type { AnswerOption, CheckResult } from "./check-answer";
import { AnswerOptions, CheckAnswer } from "./CheckAnswer";

export interface CheckRecordProps {
	/** The question of the criterion. */
	question: string;
	/**
	 * The one thing that the answer is about: the work (`ItemReference`), or the part of it where the
	 * page already names the work.
	 */
	subject?: ReactNode;
	/** When the Check was recorded, as a rendered time. Absent where the page gives the time of its review. */
	time?: ReactNode;
	result: CheckResult;
	/** How a measurement was taken. */
	method?: string;
	/** The options of the criterion, so the reader can hold the answer against each description. */
	options?: readonly AnswerOption[];
	/** True for a rubric, whose levels have an order. */
	ordered?: boolean;
	/** Why this answer, in the words of the Check. */
	explanation?: ReactNode;
	/** The quoted evidence of the answer itself. */
	evidence?: ReactNode;
	/** What the Check could not read or left out, as one sentence. */
	notRead?: string;
	/** Each evaluator with what it returned, and the rule that accepted the answer. */
	howAnswered?: ReactNode;
	/** The Findings that explain the answer (`FindingRecord`). A Check can have none and still counts. */
	findings?: ReactNode;
	/** The reader's say on the Check (`Disagreement`). */
	disagreement?: ReactNode;
	/** One step below the heading that the Check stands under. Its Findings take the next step. */
	headingLevel?: 3 | 4;
}

/**
 * One Check: the question, what it was asked about, the answer and why. Its Findings come after it.
 * An answer without a Finding says that it still counts, as it does in the standing.
 */
export function CheckRecord({
	question,
	subject,
	time,
	result,
	method,
	options,
	ordered,
	explanation,
	evidence,
	notRead,
	howAnswered,
	findings,
	disagreement,
	headingLevel = 4,
}: CheckRecordProps) {
	const Heading = `h${headingLevel}` as const;
	const chosen =
		result.status === "ANSWERED" && result.answer.form !== "measurement"
			? result.answer.option.key
			: undefined;
	return (
		<article className="flex min-w-0 flex-col gap-3 rounded-xl border bg-card p-4">
			<header className="flex flex-col gap-2">
				{(subject !== undefined || time !== undefined) && (
					<div className="flex flex-wrap items-center justify-between gap-x-3 gap-y-1 text-sm text-muted-foreground">
						<span className="min-w-0 flex-[1_1_16rem]">{subject}</span>
						<span className="shrink-0 text-xs">{time}</span>
					</div>
				)}
				<Heading className="text-sm font-medium wrap-anywhere">{question}</Heading>
				<CheckAnswer result={result} method={method} />
			</header>
			{explanation !== undefined && <div className="text-sm">{explanation}</div>}
			{options !== undefined && (
				<Collapsible>
					<CollapsibleSummary>What each answer means</CollapsibleSummary>
					<CollapsibleContent>
						<div className="pt-2">
							<AnswerOptions options={options} chosen={chosen} ordered={ordered} />
						</div>
					</CollapsibleContent>
				</Collapsible>
			)}
			{evidence}
			{notRead !== undefined && (
				<p className="text-sm text-muted-foreground">Not read: {notRead}</p>
			)}
			{howAnswered !== undefined && (
				<Collapsible>
					<CollapsibleSummary>How this was answered</CollapsibleSummary>
					<CollapsibleContent>
						<div className="pt-2 text-sm">{howAnswered}</div>
					</CollapsibleContent>
				</Collapsible>
			)}
			{findings ??
				(result.status === "ANSWERED" && (
					<p className="text-xs text-muted-foreground">No Finding. This answer still counts.</p>
				))}
			{disagreement}
		</article>
	);
}
