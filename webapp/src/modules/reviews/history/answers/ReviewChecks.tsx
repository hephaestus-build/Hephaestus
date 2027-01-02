import type { ReactNode } from "react";

import { Section } from "@/components/patterns/page/Section";

import { countOf } from "@/domain/reviews/check-answer";

export interface ReviewChecksProps {
	/** How many Findings are active. */
	openFindingCount: number;
	/**
	 * The Findings (`FindingRecord`): the active ones, then those that no longer count, folded with
	 * their number.
	 */
	findings?: ReactNode;
	/** How many Checks the review recorded, answers and non-answers together. */
	checkCount: number;
	/**
	 * For each question, its answers and what the review left out and why. It stands before the Checks,
	 * so no Check below is read without it.
	 */
	questions?: ReactNode;
	/**
	 * The Checks by what they were asked about (`SubjectChecks`): those to look at, then the rest,
	 * folded with its number.
	 */
	checks?: ReactNode;
}

/**
 * What one review recorded. Its result comes first: the Findings that are open. The Checks follow as
 * their basis.
 */
export function ReviewChecks({
	openFindingCount,
	findings,
	checkCount,
	questions,
	checks,
}: ReviewChecksProps) {
	return (
		<div className="flex flex-col gap-8">
			<Section
				level={2}
				title="Findings"
				description={openFindingCount === 0 ? undefined : `${openFindingCount} open`}
			>
				<div className="flex flex-col gap-3">
					{openFindingCount === 0 && (
						<p className="text-sm text-muted-foreground">This review has no open Finding.</p>
					)}
					{findings}
				</div>
			</Section>
			<Section
				level={2}
				title="Checks"
				description={
					checkCount === 0 ? undefined : countOf(checkCount, { one: "Check", many: "Checks" })
				}
			>
				<div className="flex flex-col gap-6">
					{checkCount === 0 && (
						<p className="text-sm text-muted-foreground">This review recorded no Check.</p>
					)}
					{questions}
					{checks !== undefined && <div className="flex flex-col gap-3">{checks}</div>}
				</div>
			</Section>
		</div>
	);
}
