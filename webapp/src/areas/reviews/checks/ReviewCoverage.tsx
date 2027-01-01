import { formatNumber } from "@/lib/numbers";

import { type AnswerCount, AnswerCounts } from "./AnswerCounts";
import { type CountNoun, countOf } from "./check-answer";

/** How a review chose what it examined for one question. */
export type CoverageMethod = "EXHAUSTIVE" | "SAMPLED" | "EXPLORATORY";

export interface CriterionCoverage {
	key: string;
	question: string;
	/** What one examined thing is: "comment", "comments". */
	subject: CountNoun;
	method: CoverageMethod;
	/** What the review found of this kind in the work. */
	found: number;
	/** Of those, what the criterion can be asked about. */
	eligible: number;
	/** Of those, what the review examined. */
	examined: number;
	/** Why the rest was not examined, each reason with its count. */
	notExamined: readonly { reason: string; count: number }[];
	/** The answers of this review, where the question has options. */
	answers?: readonly AnswerCount[];
}

export interface ReviewCoverageProps {
	criteria: readonly CriterionCoverage[];
}

/**
 * What a review looked at, for each question: how it chose, how much it examined, and why it left
 * the rest. A review that examined a part never reads as one that examined all.
 */
export function ReviewCoverage({ criteria }: ReviewCoverageProps) {
	if (criteria.length === 0) {
		return <p className="text-sm text-muted-foreground">This review asked no question yet.</p>;
	}
	return (
		<ul className="flex flex-col divide-y rounded-lg border text-sm">
			{criteria.map((criterion) => (
				<li key={criterion.key} className="flex flex-col gap-1 px-3 py-2.5">
					<span className="font-medium wrap-anywhere">{criterion.question}</span>
					<span>{examinedText(criterion)}</span>
					{criterion.found !== criterion.eligible && (
						<span className="text-muted-foreground">
							Found {countOf(criterion.found, criterion.subject)}. The question applies to{" "}
							{countOf(criterion.eligible, criterion.subject)}.
						</span>
					)}
					{criterion.notExamined.length > 0 && (
						<span className="text-muted-foreground">
							Not examined:{" "}
							{criterion.notExamined
								.map(({ reason, count }) => `${formatNumber(count)} ${reason}`)
								.join(", ")}
							.
						</span>
					)}
					{criterion.answers !== undefined && (
						<div className="pt-1.5">
							<AnswerCounts answers={criterion.answers} label={`Answers: ${criterion.question}`} />
						</div>
					)}
				</li>
			))}
		</ul>
	);
}

function examinedText({ method, examined, eligible, subject }: CriterionCoverage): string {
	if (eligible === 0) {
		return `No ${subject.one} to examine.`;
	}
	const part = `${formatNumber(examined)} of ${countOf(eligible, subject)}`;
	if (method === "EXHAUSTIVE") {
		if (examined < eligible) {
			return `Examined ${part}.`;
		}
		return eligible === 1
			? `Examined the one ${subject.one}.`
			: `Examined all ${countOf(eligible, subject)}.`;
	}
	return method === "SAMPLED"
		? `Examined ${part}, chosen as a sample.`
		: `Examined ${part}, where the work pointed. This was no complete read.`;
}
