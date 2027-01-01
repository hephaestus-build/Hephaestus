import { createContext, use } from "react";

import type { EvidenceSourceDef } from "@/domain/evidence/evidence-source-defs";
import { evidenceArtwork, useWorkGlyph } from "@/domain/integrations/artwork";
import type { ProviderReference } from "@/domain/items/item-reference";

export const EvidenceOrigin = createContext<ProviderReference | undefined>(undefined);

export function useEvidenceGlyph(source: EvidenceSourceDef) {
	const reference = use(EvidenceOrigin);
	const { kind, provider } = evidenceArtwork(reference, source);
	const Glyph = useWorkGlyph(kind ?? "", provider);
	return provider === undefined ? source.icon : Glyph;
}
