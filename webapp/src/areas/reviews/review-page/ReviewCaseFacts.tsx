import type { WorkflowFacts as Facts } from "@/api/types.gen";
import { WorkflowFacts } from "@/areas/reviews/admin/practice-reviews/WorkflowFacts";

export function ReviewCaseFacts({ facts }: { facts: Facts | null | undefined }) {
	if (!facts) {
		return null;
	}
	return (
		<>
			<WorkflowFacts facts={facts} />
			{facts.model !== undefined && facts.model.length > 0 && (
				<p className="text-sm text-muted-foreground">Model: {facts.model}</p>
			)}
		</>
	);
}
