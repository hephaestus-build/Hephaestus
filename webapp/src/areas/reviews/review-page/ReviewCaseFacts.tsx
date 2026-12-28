import { WorkflowFacts } from "@/areas/reviews/admin/practice-reviews/WorkflowFacts";

import type { ReviewCaseContext } from "./review-case-model";

export function ReviewCaseFacts({
	context,
	reads,
	failedReads,
}: {
	context: ReviewCaseContext | undefined;
	reads?: number;
	failedReads?: number;
}) {
	if (context?.facts !== undefined) {
		return <WorkflowFacts facts={context.facts} />;
	}
	if (reads === undefined && !failedReads) {
		return null;
	}
	return (
		<ul className="space-y-1 text-sm text-muted-foreground">
			{reads !== undefined && <li>{reads} source reads recorded</li>}
			{!!failedReads && <li>{failedReads} source reads failed</li>}
		</ul>
	);
}
