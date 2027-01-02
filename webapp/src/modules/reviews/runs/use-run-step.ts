import {
	getEvidenceOptions,
	getMyRunStepOptions,
	getStepOptions,
} from "@/api/@tanstack/react-query.gen";
import { useEvidenceRead } from "@/runtime/tanstack-query/use-evidence-read";

/** The stored record of one step of a run, as its reader may see it. Without a step there is nothing to read. */
export function useRunStep(
	{
		workspaceSlug,
		reviewId,
		own,
		run,
	}: { workspaceSlug: string; reviewId: string; own: boolean; run: string },
	step: string | undefined,
) {
	const path = step ?? "";
	const mine = useEvidenceRead({
		...getMyRunStepOptions({ path: { workspaceSlug, review: reviewId, run, path } }),
		enabled: own && step !== undefined,
	});
	const other = useStaffRunStep(
		workspaceSlug,
		own || step === undefined ? undefined : { run, detailId: step },
	);
	return own ? mine : other;
}

/** What one check of a run read and searched, as staff read it. */
export function useRunEvidence(workspaceSlug: string, run: string, target: string) {
	return useEvidenceRead(getEvidenceOptions({ path: { workspaceSlug, run, id: target } }));
}

/** Staff can follow a recorded step from the run or from a model call. */
export function useStaffRunStep(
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
