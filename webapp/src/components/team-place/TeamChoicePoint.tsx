import type { ReactElement } from "react";

import { Button } from "@/components/ui/button";

import type { TeamAnchor, TeamChoicePoint as TeamChoicePointData } from "./team-place-entries";
import { TeamCitations } from "./TeamCitations";

export interface TeamChoicePointProps {
	choicePoint: TeamChoicePointData;
	anchorLink?: (anchor: TeamAnchor) => ReactElement;
	/**
	 * Opens the member's form to record the team's decision on this problem, with the prompt and any draft note. Without
	 * it, or when the problem no longer exists, the options show alone.
	 */
	onRecordDecision?: (choicePoint: TeamChoicePointData) => void;
}

/**
 * The options Hephaestus proposes where a review leaves the team a real choice on one problem. They are proposals:
 * choosing one records nothing, and only a member's own Record writes the team's decision.
 */
export function TeamChoicePoint({
	choicePoint,
	anchorLink,
	onRecordDecision,
}: TeamChoicePointProps) {
	const problemGone = choicePoint.problemId === undefined;
	return (
		<section
			aria-label="A choice for the team"
			className="flex flex-col gap-2 rounded-lg border p-3 text-sm"
		>
			<p className="font-medium text-foreground">A choice for the team</p>
			<ul className="list-disc pl-5">
				{choicePoint.options.map((option) => (
					<li key={option.id} dir="auto">
						{option.text}
					</li>
				))}
			</ul>
			<TeamCitations citations={choicePoint.citations} anchorLink={anchorLink} />
			{problemGone ? (
				<>
					{/* The record form shows the draft note, and it cannot open without a problem, so the note shows here. */}
					{choicePoint.draftNote !== undefined && (
						<div className="flex flex-col gap-1">
							<p className="text-muted-foreground">Hephaestus’s draft note</p>
							<p dir="auto" className="whitespace-pre-line">
								{choicePoint.draftNote}
							</p>
						</div>
					)}
					<p className="text-muted-foreground">
						The problem this choice is about no longer exists, so no decision can be recorded on it.
					</p>
				</>
			) : (
				<p className="text-muted-foreground">
					Hephaestus proposes these options. A member records the team’s decision.
				</p>
			)}
			{onRecordDecision !== undefined && !problemGone && (
				<Button
					variant="outline"
					size="sm"
					className="w-fit"
					onClick={() => onRecordDecision(choicePoint)}
				>
					Record a decision
				</Button>
			)}
		</section>
	);
}
