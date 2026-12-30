import { use, type ReactNode } from "react";
import type { EvidenceCitation } from "@/api/types.gen";
import { EvidenceOrigin, useEvidenceGlyph } from "@/areas/reviews/vocabulary/evidence-origin";
import { CitationEvidence } from "@/integrations/citations/CitationEvidence";

import { definitionFor } from "@/components/patterns/status/status-def";
import {
	codeCitationLocator,
	DIFF_SIDE_LABELS,
	evidenceSourceDef,
	type EvidenceSourceGroup,
	groupCitationsBySource,
} from "@/components/practice-vocabulary/evidence-source-defs";

export interface ResultEvidenceProps {
	citations: EvidenceCitation[];
	children?: ReactNode;
	hidden?: boolean;
	/** One step below the heading the evidence stands under: `h4` under a section, `h5` under a subsection. */
	headingLevel?: 4 | 5;
}

export function ResultEvidence({
	citations,
	children,
	hidden = false,
	headingLevel = 4,
}: ResultEvidenceProps) {
	if (hidden) {
		return (
			<p className="text-sm text-muted-foreground">
				Quoted evidence is hidden because access to its sources could not be verified.
			</p>
		);
	}
	if (citations.length === 0) {
		return (
			<>
				<p className="text-sm text-muted-foreground">
					Nothing was quoted, so there is no passage to check this against.
				</p>
				{children}
			</>
		);
	}
	const groups = groupCitationsBySource(citations);

	return (
		<div className="space-y-4">
			{groups.length > 1 && (
				<p className="text-sm text-muted-foreground">
					{citations.length} passages from {groups.length} sources.
				</p>
			)}
			{groups.map((group, index) => (
				<EvidenceSourceSection key={group.sourceKind} group={group} headingLevel={headingLevel}>
					{index === groups.length - 1 ? children : undefined}
				</EvidenceSourceSection>
			))}
		</div>
	);
}

function EvidenceSourceSection({
	group,
	children,
	headingLevel,
}: {
	group: EvidenceSourceGroup;
	children?: ReactNode;
	headingLevel: 4 | 5;
}) {
	const { def, citations } = group;
	const Icon = useEvidenceGlyph(def);
	const Heading = headingLevel === 4 ? "h4" : "h5";
	return (
		<section className="space-y-3">
			<div className="flex min-w-0 items-start gap-3">
				<span className="mt-0.5 flex size-8 shrink-0 items-center justify-center rounded-md border bg-muted">
					<Icon className="size-4 text-muted-foreground" aria-hidden />
				</span>
				<div className="min-w-0 flex-1">
					<Heading className="text-sm font-medium break-words">{def.label}</Heading>
					<p className="text-xs break-words text-muted-foreground">{def.description}</p>
				</div>
				<span className="shrink-0 text-xs text-muted-foreground">
					{citations.length === 1 ? "1 passage" : `${citations.length} passages`}
				</span>
			</div>
			<CitationEvidence citations={citations} reference={use(EvidenceOrigin)}>
				{children}
			</CitationEvidence>
		</section>
	);
}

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
