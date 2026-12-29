import { hashKey, useQuery, type QueryKey, type UseQueryOptions } from "@tanstack/react-query";

import { getBoardEvidenceOptions, getOwnEvidenceOptions } from "@/api/@tanstack/react-query.gen";
import type { EvidencePiece } from "@/api/types.gen";
import type {
	BoardReaderProps,
	EvidenceState,
	OwnReaderProps,
} from "@/integrations/citations/readers";
import { panelState } from "@/lib/panel-state";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export {
	BoardEvidenceReaderContext,
	EvidenceReaderContext,
} from "@/integrations/citations/readers";

function useEvidence<TKey extends QueryKey, TError>(
	reader: string,
	options: UseQueryOptions<EvidencePiece, TError, EvidencePiece, TKey>,
): EvidenceState {
	const query = useQuery({
		...options,
		queryKeyHashFn: (key) => hashKey([key, reader]),
		gcTime: 0,
		staleTime: 0,
		refetchOnMount: "always",
		refetchOnWindowFocus: false,
		refetchOnReconnect: false,
		retry: false,
	});
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	// Another open disclosure can keep the same query alive. Wait for this read's access check.
	return panelState(query, (piece): EvidenceState =>
		query.isFetchedAfterMount ? { status: "ready", piece } : { status: "loading" },
	);
}

/** Mount only inside an open disclosure on the developer’s own result. */
export function OwnEvidenceReader({ workspaceSlug, reader, request, children }: OwnReaderProps) {
	const { resultId, locator } = request;
	const { piece, ...query } = locator;
	const state = useEvidence(
		reader,
		getOwnEvidenceOptions({ path: { workspaceSlug, resultId, piece }, query }),
	);
	return children(state);
}

/** Use the editor's host session for this read. The query key never contains its token. */
export function BoardEvidenceReader({
	workspaceSlug,
	reader,
	auth,
	request,
	children,
}: BoardReaderProps) {
	const { boardKey, reviewId, resultId, index } = request;
	const state = useEvidence(
		reader,
		getBoardEvidenceOptions({
			auth,
			path: { workspaceSlug, boardKey, reviewId, resultId, index },
		}),
	);
	return children(state);
}
