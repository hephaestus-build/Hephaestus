import type { EvidenceCitation, ResultEvidence } from "@/api/types.gen";
import { evidenceSourceDef } from "@/components/practice-vocabulary/evidence-source-defs";
import { andList, hasText } from "@/lib/text";

export interface EvidenceLocation {
	/** Absent on a historical citation that recorded no file. */
	path?: string;
	/** Absent on a historical citation that recorded no lines. */
	startLine?: number;
	endLine?: number;
	sourceKind: string;
	side?: "OLD" | "NEW";
	/** The commit a quote from the repository's history was verified against. */
	commit?: string;
	/** Absent where the citation recorded only its place. */
	snippet?: string;
}

// The index addresses one occurrence in the review. Matching kinds or coordinates do not prove
// that two quotes came from the same object or the same diff hunk.
export function toEvidenceLocations(citations: readonly EvidenceCitation[]): EvidenceLocation[] {
	return citations.map((citation) => ({
		path: citation.path ?? undefined,
		startLine: citation.startLine ?? undefined,
		endLine: citation.endLine ?? undefined,
		sourceKind: citation.sourceKind,
		// A side that this build does not know is left out rather than drawn as old or new.
		side: citation.side === "OLD" || citation.side === "NEW" ? citation.side : undefined,
		commit: citation.commit ?? undefined,
		snippet: citation.quote ?? undefined,
	}));
}

/** One pair of the "What was checked" list: the muted term, and the reviewer's own words for it. */
export interface EvidenceCheck {
	term: string;
	detail: string;
}

export function toEvidenceCheck(evidence: ResultEvidence | null): EvidenceCheck[] {
	const search = evidence?.search;
	if (search) {
		return [
			...writtenCheck("Looked for", search.lookedFor),
			...consultedCheck(search.consulted),
			...writtenCheck("How far it reached", search.boundary),
			...writtenCheck("What it found", search.hits),
		];
	}
	const inapplicability = evidence?.inapplicability;
	if (inapplicability) {
		return [
			...writtenCheck("Applies when", inapplicability.prerequisite),
			...consultedCheck(inapplicability.consulted),
			...writtenCheck("Nothing to judge because", inapplicability.ruledOutBy),
			...writtenCheck("What it found", inapplicability.hits),
		];
	}
	return [];
}

function writtenCheck(term: string, detail: string | undefined): EvidenceCheck[] {
	return hasText(detail) ? [{ term, detail }] : [];
}

/** The sources a warrant names, in the registry's words; nothing consulted is no pair at all. */
function consultedCheck(consulted: string[] | undefined): EvidenceCheck[] {
	if (consulted === undefined || consulted.length === 0) {
		return [];
	}
	return [{ term: "Read", detail: andList.format(consulted.map(sourceLabel)) }];
}

const sourceLabel = (sourceKind: string) => evidenceSourceDef(sourceKind).label;

export function splitPath(path: string): { directory: string; fileName: string } {
	const lastSlash = path.lastIndexOf("/");
	if (lastSlash === -1) {
		return { directory: "", fileName: path };
	}
	return { directory: path.slice(0, lastSlash + 1), fileName: path.slice(lastSlash + 1) };
}
export function evidenceLineRangeLabel({
	startLine,
	endLine,
}: EvidenceLocation): string | undefined {
	if (startLine === undefined) {
		return undefined;
	}
	if (endLine !== undefined && endLine !== startLine) {
		return `lines ${startLine} to ${endLine}`;
	}
	return `line ${startLine}`;
}
