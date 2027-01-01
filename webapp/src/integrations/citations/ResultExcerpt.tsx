import { use } from "react";

import { LazyEvidenceExcerpt } from "./evidence-scope";
import { EvidenceReaderContext, type EvidenceState } from "./readers";

/** What a reader sees when the answer is not the piece that they asked for. */
export const unavailable: EvidenceState = { status: "ready", piece: { kind: "UNAVAILABLE" } };

/** Reads a released header or posted comment only while the check is in view. */
export function ResultExcerpt({
	checkId,
	piece,
}: {
	checkId: string;
	piece: "HEADER" | "COMMENT";
}) {
	const scope = use(EvidenceReaderContext);
	if (!scope) {
		return null;
	}
	const { workspaceSlug, reader, Reader } = scope;
	return (
		<Reader
			key={JSON.stringify([workspaceSlug, reader, checkId, piece])}
			workspaceSlug={workspaceSlug}
			reader={reader}
			request={{ checkId, locator: { piece } }}
		>
			{(state) => (
				<LazyEvidenceExcerpt
					state={state.status === "ready" && state.piece.kind !== piece ? unavailable : state}
				/>
			)}
		</Reader>
	);
}
