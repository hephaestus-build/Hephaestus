import type { ResultEvidence } from "@/api/types.gen";
import { evidenceSourceDef } from "@/components/practice-vocabulary/evidence-source-defs";
import { andList, hasText } from "@/lib/text";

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
