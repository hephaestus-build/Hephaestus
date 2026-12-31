import type { EvidenceCitation } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";
import {
	codeCitationLocator,
	DIFF_SIDE_LABELS,
	evidenceSourceDef,
} from "@/components/practice-vocabulary/evidence-source-defs";

type CitationPlace = Pick<
	EvidenceCitation,
	"sourceKind" | "path" | "startLine" | "endLine" | "side"
>;

/**
 * Where a passage sits in the work. Only a code citation has such a place: any other coordinate
 * points into the serialized input the review read, which is not a location in the source app.
 */
export function citationLocation(citation: CitationPlace): string | undefined {
	const { path, startLine, endLine } = citation;
	if (path === null || evidenceSourceDef(citation.sourceKind).locator !== "code") {
		return undefined;
	}
	return startLine === null
		? path
		: codeCitationLocator({ path, startLine, endLine: endLine ?? undefined });
}

export function citationSide(citation: CitationPlace): string | undefined {
	return evidenceSourceDef(citation.sourceKind).locator === "code" && citation.side !== null
		? definitionFor(DIFF_SIDE_LABELS, citation.side, undefined)
		: undefined;
}
