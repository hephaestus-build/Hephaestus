import type { ReactNode } from "react";

import type { ReviewWorkflow } from "@/api/types.gen";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";

import { reviewWorkflowDef, reviewWorkflowReason } from "./review-workflow-state";

export interface ReviewWorkflowsProps {
	workflows: readonly ReviewWorkflow[];
	/** The reader looks at a review of their own work. */
	own?: boolean;
	/** Puts a link or a button around the name of a workflow. */
	name?: (workflow: ReviewWorkflow) => ReactNode;
}

/** The workflows of one review: whether each has its answer, and why not. */
export function ReviewWorkflows({ workflows, own = false, name }: ReviewWorkflowsProps) {
	return (
		<ul aria-label="Workflows" className="divide-y text-sm">
			{workflows.map((workflow) => {
				const reason = reviewWorkflowReason(workflow, own);
				return (
					<li key={workflow.key} className="grid min-w-0 gap-1 py-3 first:pt-0 last:pb-0">
						<div className="flex min-w-0 flex-wrap items-center gap-x-3 gap-y-1">
							<span className="min-w-0 font-medium wrap-anywhere">
								{name?.(workflow) ?? workflow.name}
							</span>
							<StatusBadge def={reviewWorkflowDef(workflow)} />
						</div>
						{reason !== undefined && <p className="text-muted-foreground">{reason}</p>}
					</li>
				);
			})}
		</ul>
	);
}
