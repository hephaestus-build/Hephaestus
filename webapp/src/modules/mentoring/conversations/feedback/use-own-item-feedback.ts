import { listOwnItemFeedbackOptions } from "@/api/@tanstack/react-query.gen";
import { useEvidenceRead } from "@/runtime/tanstack-query/use-evidence-read";

/** The reader's own feedback on one piece of work. */
export function useOwnItemFeedback(workspaceSlug: string, itemId: string) {
	return useEvidenceRead(listOwnItemFeedbackOptions({ path: { workspaceSlug, itemId } }));
}
