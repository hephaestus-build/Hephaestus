import { hashKey } from "@tanstack/react-query";

import { getOwnCheckOptions } from "@/api/@tanstack/react-query.gen";
import { useEvidenceRead } from "@/runtime/tanstack-query/use-evidence-read";

/** One of the reader's own checks, with its evidence. Without an id there is nothing to read. */
export function useOwnCheck(workspaceSlug: string, checkId: string | undefined) {
	return useEvidenceRead({
		...getOwnCheckOptions({ path: { workspaceSlug, checkId: checkId ?? "" } }),
		enabled: checkId !== undefined,
	});
}

/**
 * The later check that a problem links to. A cached check from another row cannot answer whether this
 * `reader` can still open the link, so each reader has a read of its own.
 */
export function useFollowUpCheck(workspaceSlug: string, checkId: string, reader: string) {
	return useEvidenceRead({
		...getOwnCheckOptions({ path: { workspaceSlug, checkId } }),
		queryKeyHashFn: (key) => hashKey([key, reader, "follow-up"]),
	});
}
