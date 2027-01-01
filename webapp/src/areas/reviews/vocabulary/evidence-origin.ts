import { createContext, use } from "react";

import {
	evidenceArtwork,
	type EvidenceSourceDef,
} from "@/components/practice-vocabulary/evidence-source-defs";
import { useWorkGlyph } from "@/integrations/artwork";
import type { ProviderReference } from "@/lib/item-reference";

export const EvidenceOrigin = createContext<ProviderReference | undefined>(undefined);

export function useEvidenceGlyph(source: EvidenceSourceDef) {
	const reference = use(EvidenceOrigin);
	const { kind, provider } = evidenceArtwork(reference, source);
	const Glyph = useWorkGlyph(kind ?? "", provider);
	return provider === undefined ? source.icon : Glyph;
}
