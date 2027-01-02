import { getEvidenceOptions, getStepOptions } from "@/api/@tanstack/react-query.gen";
import { useEvidenceRead } from "@/runtime/tanstack-query/use-evidence-read";

/** What one check of a run read and searched, as staff read it. */
export function useRunEvidence(workspaceSlug: string, run: string, target: string) {
	return useEvidenceRead(getEvidenceOptions({ path: { workspaceSlug, run, id: target } }));
}

/**
 * The stored record of one step of a run, as its reader may see it. A model call names its step too. Without a link there
 * is nothing to read.
 */
export function useRunStep(
	workspaceSlug: string,
	link: { run: string; detailId: string } | undefined,
	refetchInterval?: number,
) {
	return useEvidenceRead({
		...getStepOptions({
			path: { workspaceSlug, run: link?.run ?? "", path: link?.detailId ?? "" },
		}),
		enabled: link !== undefined,
		refetchInterval,
	});
}
