import { hashKey, useQuery } from "@tanstack/react-query";

import { getOwnEvidenceOptions } from "@/api/@tanstack/react-query.gen";
import type { EvidenceState, OwnReaderProps } from "@/integrations/citations/readers";
import { panelState } from "@/lib/panel-state";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export { EvidenceReaderContext } from "@/integrations/citations/readers";

/** Mount only inside an open disclosure on the developer’s own result. */
export function OwnEvidenceReader({ workspaceSlug, reader, request, children }: OwnReaderProps) {
	const { resultId, locator } = request;
	const { piece, ...query } = locator;
	const options = getOwnEvidenceOptions({ path: { workspaceSlug, resultId, piece }, query });
	const read = useQuery({
		...options,
		queryKeyHashFn: (key) => hashKey([key, reader]),
		gcTime: 0,
		staleTime: 0,
		refetchOnMount: "always",
		refetchOnWindowFocus: false,
		refetchOnReconnect: false,
		retry: false,
	});
	useQueryReadRefusal(options.queryKey, read.isError, read.error);
	// Another open disclosure can keep the same query alive. Wait for this read's access check.
	return children(
		panelState(read, (found): EvidenceState =>
			read.isFetchedAfterMount ? { status: "ready", piece: found } : { status: "loading" },
		),
	);
}
