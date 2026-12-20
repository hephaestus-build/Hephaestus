import type { ReactNode } from "react";

import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";

export interface ProblemDecisionActionProps {
	/** The team already has a decision on the problem, so a record replaces it. */
	hasDecision: boolean;
	open: boolean;
	onOpenChange: (open: boolean) => void;
	/** The form that records the decision. Opening it records nothing. */
	children: ReactNode;
}

/** Opens the form that records a team decision on one problem of a review. Only the form's Record writes. */
export function ProblemDecisionAction({
	hasDecision,
	open,
	onOpenChange,
	children,
}: ProblemDecisionActionProps) {
	return (
		<Collapsible open={open} onOpenChange={onOpenChange}>
			<CollapsibleTrigger render={<Button variant="outline" size="xs" className="w-fit" />}>
				{hasDecision ? "Record a new decision" : "Record a decision"}
			</CollapsibleTrigger>
			<CollapsibleContent>
				<div className="mt-3 max-w-xl rounded-lg border p-3">{children}</div>
			</CollapsibleContent>
		</Collapsible>
	);
}
