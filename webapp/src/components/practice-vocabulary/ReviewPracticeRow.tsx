import type { ReactNode } from "react";

import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Item, ItemActions, ItemContent, ItemTitle } from "@/components/ui/item";
import { OUTCOME_DEFS, type Outcome } from "./outcome-defs";
import { REVIEW_PRACTICE_STATUS_DEFS, type ReviewPracticeStatus } from "./review-status-defs";

export interface ReviewPracticeRowProps {
	name: ReactNode;
	version?: number | null;
	state: { status: ReviewPracticeStatus } | { outcome: Outcome } | undefined;
	children?: ReactNode;
}

/** The practice, the version that ran, and either its result or the state of the run. */
function practiceDefinition(state: ReviewPracticeRowProps["state"]) {
	if (state === undefined) {
		return;
	}
	return "outcome" in state
		? definitionFor(OUTCOME_DEFS, state.outcome)
		: definitionFor(REVIEW_PRACTICE_STATUS_DEFS, state.status);
}

export function ReviewPracticeRow({ name, version, state, children }: ReviewPracticeRowProps) {
	const definition = practiceDefinition(state);
	return (
		<li className="min-w-0">
			<Item variant="row">
				<ItemContent>
					<ItemTitle>
						{name}
						{version != null && (
							<span className="font-normal text-muted-foreground">Version {version}</span>
						)}
					</ItemTitle>
				</ItemContent>
				{definition && (
					<ItemActions>
						<StatusBadge def={definition} />
					</ItemActions>
				)}
			</Item>
			{children}
		</li>
	);
}
