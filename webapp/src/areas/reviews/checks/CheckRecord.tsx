import { ArrowRightIcon } from "lucide-react";
import type { ReactElement, ReactNode } from "react";

import { Button } from "@/components/ui/button";

import type { CheckResult } from "./check-answer";
import { CheckAnswer } from "./CheckAnswer";

export interface CheckRecordProps {
	/** The question that the Check answers. */
	question: string;
	/**
	 * The one thing that the answer is about: the work (`ItemReference`), or the part of it where the
	 * page already names the work.
	 */
	subject?: ReactNode;
	/**
	 * Whose part of the work the question is about: the role that the question names, and the people
	 * in it, who need no account here. Absent where the question is about the work only.
	 */
	responsible?: { role: string; people: ReactNode };
	/** When the Check was recorded, as a rendered time. Absent where the page gives the time of its review. */
	time?: ReactNode;
	result: CheckResult;
	/** How a measurement was taken. */
	method?: string;
	/** Why this answer, in the words of the Check. */
	explanation?: ReactNode;
	/** The Findings that explain the answer (`FindingRecord`). A chosen option can have none and still counts. */
	findings?: ReactNode;
	/** The reader's say on the Check (`Disagreement`). */
	disagreement?: ReactNode;
	/** The router link to the opened Check, which has its evidence and how it was answered. */
	detailLink?: ReactElement;
	/** One step below the heading that the Check stands under. Its Findings take the next step. */
	headingLevel?: 3 | 4;
}

/**
 * One Check in a list: the question, what it was asked about, the answer and why. Its Findings come
 * after it. A chosen option without a Finding says that it still counts, as it does in the standing.
 * A measurement counts in no standing, so it says nothing of the kind. The opened Check
 * (`CheckDetail`) has the options, the evidence and how the Check was answered.
 */
export function CheckRecord({
	question,
	subject,
	responsible,
	time,
	result,
	method,
	explanation,
	findings,
	disagreement,
	detailLink,
	headingLevel = 4,
}: CheckRecordProps) {
	const Heading = `h${headingLevel}` as const;
	return (
		<article className="flex min-w-0 flex-col gap-3 rounded-xl border bg-card p-4">
			<header className="flex flex-col gap-2">
				{(subject !== undefined || time !== undefined) && (
					<div className="flex flex-wrap items-center justify-between gap-x-3 gap-y-1 text-sm text-muted-foreground">
						<span className="min-w-0 flex-[1_1_16rem]">{subject}</span>
						<span className="shrink-0 text-xs">{time}</span>
					</div>
				)}
				{responsible !== undefined && (
					<p className="flex flex-wrap items-center gap-x-1.5 gap-y-1 text-xs">
						<span className="text-muted-foreground">{responsible.role}:</span>
						{responsible.people}
					</p>
				)}
				<Heading className="text-sm font-medium wrap-anywhere">{question}</Heading>
				<CheckAnswer result={result} method={method} />
			</header>
			{explanation !== undefined && <div className="text-sm">{explanation}</div>}
			{findings ??
				(result.status === "ANSWERED" && result.answer.form !== "measurement" && (
					<p className="text-xs text-muted-foreground">No Finding. This answer still counts.</p>
				))}
			{(detailLink !== undefined || disagreement !== undefined) && (
				<div className="flex flex-wrap items-center gap-x-4 gap-y-2">
					{disagreement}
					{detailLink !== undefined && (
						<Button
							variant="ghost"
							size="sm"
							className="ms-auto"
							// Each link of a list needs a name of its own.
							aria-label={`Open check: ${question}`}
							render={detailLink}
						>
							Open check
							<ArrowRightIcon aria-hidden className="rtl:-scale-x-100" />
						</Button>
					)}
				</div>
			)}
		</article>
	);
}
