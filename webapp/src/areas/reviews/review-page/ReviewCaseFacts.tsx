import type { Facts } from "@/areas/reviews/admin/practice-reviews/review-call-types";
import { WorkflowFacts } from "@/areas/reviews/admin/practice-reviews/WorkflowFacts";

export function ReviewCaseFacts({
	facts,
	reads,
	failedReads,
}: {
	facts: Facts | undefined;
	reads?: number;
	failedReads?: number;
}) {
	if (facts !== undefined) {
		return <WorkflowFacts facts={facts} />;
	}
	const failures = failedReads ?? 0;
	if (reads === undefined && failures === 0) {
		return null;
	}
	return (
		<ul className="space-y-1 text-sm text-muted-foreground">
			{reads !== undefined && <li>{reads} source reads recorded</li>}
			{failures > 0 && <li>{failures} source reads failed</li>}
		</ul>
	);
}
