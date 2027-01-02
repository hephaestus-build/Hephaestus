import { use, type ReactNode } from "react";
import type { EvidenceCitation } from "@/api/types.gen";
import { EvidenceOrigin } from "@/areas/reviews/vocabulary/evidence-origin";
import { CitationEvidence } from "@/domain/evidence/CitationEvidence";

import {
	type EvidenceSourceDef,
	type EvidenceSourceGroup,
	groupCitationsBySource,
} from "@/domain/evidence/evidence-source-defs";
import { evidenceArtwork, useWorkGlyph } from "@/domain/integrations/artwork";

interface CheckEvidenceProps {
	citations: EvidenceCitation[];
	children?: ReactNode;
	hidden?: boolean;
	/** One step below the heading the evidence stands under: `h4` under a section, `h5` under a subsection. */
	headingLevel?: 4 | 5;
}

export function CheckEvidence({
	citations,
	children,
	hidden = false,
	headingLevel = 4,
}: CheckEvidenceProps) {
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

function useEvidenceGlyph(source: EvidenceSourceDef) {
	const reference = use(EvidenceOrigin);
	const { kind, provider } = evidenceArtwork(reference, source);
	const Glyph = useWorkGlyph(kind ?? "", provider);
	return provider === undefined ? source.icon : Glyph;
}
