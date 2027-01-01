import type { ReactNode } from "react";

import { Section } from "@/components/patterns/page/Section";

import { countOf } from "./check-answer";

export interface ReviewChecksProps {
	/**
	 * What the review looked at, for each question: found, examined, left out and why, and the answers
	 * (`WorkflowPicture` with its review). Where the page has it, it comes first, so no count below
	 * is read without it.
	 */
	picture?: ReactNode;
	/** How many Checks the review recorded, answers and non-answers together. */
	checkCount: number;
	/** The Checks, each with its Findings (`CheckRecord`). */
	checks: ReactNode;
	/** How many Findings belong to no Check. */
	otherFindingCount: number;
	/** The Findings that belong to no Check (`FindingRecord`). */
	otherFindings?: ReactNode;
}

/**
 * What one review recorded: what it looked at, then its Checks with their Findings, then what it
 * noticed outside every Check.
 */
export function ReviewChecks({
	picture,
	checkCount,
	checks,
	otherFindingCount,
	otherFindings,
}: ReviewChecksProps) {
	return (
		<div className="flex flex-col gap-8">
			{picture !== undefined && (
				<Section level={2} title="What this review looked at">
					{picture}
				</Section>
			)}
			<Section
				level={2}
				title="Checks"
				description={
					checkCount === 0 ? undefined : countOf(checkCount, { one: "Check", many: "Checks" })
				}
			>
				{checkCount === 0 ? (
					<p className="text-sm text-muted-foreground">This review recorded no Check.</p>
				) : (
					<div className="flex flex-col gap-3">{checks}</div>
				)}
			</Section>
			{otherFindingCount > 0 && (
				<Section
					level={2}
					title="Also noticed"
					description="Findings that answer no question of a practice. They count in no standing."
				>
					<div className="flex flex-col gap-3">{otherFindings}</div>
				</Section>
			)}
		</div>
	);
}
