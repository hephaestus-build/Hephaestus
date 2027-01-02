import { getReviewCheckOptions, getReviewProblemOptions } from "@/api/@tanstack/react-query.gen";
import { useEvidenceRead } from "@/runtime/tanstack-query/use-evidence-read";

/** One check, as staff read it. Without an id there is nothing to read. */
export function useReviewCheck(workspaceSlug: string, checkId: string | undefined) {
	return useEvidenceRead({
		...getReviewCheckOptions({ path: { workspaceSlug, checkId: checkId ?? "" } }),
		enabled: checkId !== undefined,
	});
}

/** One problem, as staff read it. */
export function useReviewProblem(workspaceSlug: string, problemId: string) {
	return useEvidenceRead(getReviewProblemOptions({ path: { workspaceSlug, problemId } }));
}
