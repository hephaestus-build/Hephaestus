import { hashKey } from "@tanstack/react-query";

import { getOwnEvidenceOptions } from "@/api/@tanstack/react-query.gen";
import type { OwnReaderProps } from "@/domain/evidence/readers";
import { useEvidenceRead } from "@/runtime/tanstack-query/use-evidence-read";

export { EvidenceReaderContext } from "@/domain/evidence/readers";

/** Mount only inside an open disclosure on the developer’s own result. */
export function OwnEvidenceReader({ workspaceSlug, reader, request, children }: OwnReaderProps) {
	const { checkId, locator } = request;
	const { piece, ...query } = locator;
	const state = useEvidenceRead({
		...getOwnEvidenceOptions({ path: { workspaceSlug, checkId, piece }, query }),
		queryKeyHashFn: (key) => hashKey([key, reader]),
	});
	return children(state.status === "ready" ? { status: "ready", piece: state.data } : state);
}
