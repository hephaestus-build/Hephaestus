import type { ReactNode } from "react";

import { Section } from "@/components/patterns/page/Section";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { formatNumber } from "@/lib/numbers";

import {
	PRACTICE_STANDING_DEFS,
	type PracticeGroupStandingValue,
} from "@/areas/reviews/vocabulary/practice-group-standing-defs";
import { type AnswerCount, AnswerCounts } from "./AnswerCounts";
import { type CountNoun, countOf } from "./check-answer";

/** What the answers rest on. Checks without an answer are named here and are in no count above. */
export interface StandingCoverage {
	/** The pieces of work that the criterion could be asked about in the period. */
	eligible: number;
	/** Those that a review examined and answered. */
	examined: number;
	doesNotApply: number;
	couldNotDetermine: number;
}

export interface CriterionStandingProps {
	/** The question, in full. It is the title of the block. */
	question: string;
	/**
	 * The standing, where more than half of the answers have one interpretation. A question without
	 * one, such as a category, has none and shows only its answers.
	 */
	standing?: PracticeGroupStandingValue;
	/** The answers of the period, in the order of the criterion's options. */
	answers: readonly AnswerCount[];
	coverage: StandingCoverage;
	/** What was examined, for the sentence of the coverage: "comment", "comments". */
	subject: CountNoun;
	/** The period of the answers, in words: "October to December". */
	period: string;
	/** The Checks behind the answers, or the way to them. */
	children?: ReactNode;
}

/**
 * Where a person stands on one question: each answer with its count, then how much of the work was
 * examined, what did not apply, what stayed open, and the period. The answers are never added up to
 * one figure, and answers to different questions are never mixed. A measurement stays on its review
 * and has no block here.
 */
export function CriterionStanding({
	question,
	standing,
	answers,
	coverage,
	subject,
	period,
	children,
}: CriterionStandingProps) {
	const answered = answers.reduce((sum, { count }) => sum + count, 0);
	return (
		<Section
			size="label"
			level={3}
			title={question}
			actions={
				standing === undefined ? undefined : (
					<StatusBadge def={definitionFor(PRACTICE_STANDING_DEFS, standing)} />
				)
			}
		>
			<div className="flex flex-col gap-3">
				{answered === 0 ? (
					<p className="text-sm text-muted-foreground">No answer in this period.</p>
				) : (
					<AnswerCounts answers={answers} label={`Answers: ${question}`} />
				)}
				<p className="text-sm text-muted-foreground">{coverageText(coverage, subject, period)}</p>
				{children}
			</div>
		</Section>
	);
}

/** "14 of 18 comments examined · 2 did not apply · 1 could not be determined · October to December" */
function coverageText(
	{ eligible, examined, doesNotApply, couldNotDetermine }: StandingCoverage,
	subject: CountNoun,
	period: string,
): string {
	return [
		`${formatNumber(examined)} of ${countOf(eligible, subject)} examined`,
		doesNotApply > 0 && `${formatNumber(doesNotApply)} did not apply`,
		couldNotDetermine > 0 && `${formatNumber(couldNotDetermine)} could not be determined`,
		period,
	]
		.filter((part) => part !== false)
		.join(" · ");
}
