import { createContext, use } from "react";

import type { EvidenceSourceDef } from "@/components/practice-vocabulary/evidence-source-defs";
import { useWorkGlyph } from "@/integrations/registry";
import { isAvailableReference, type ProviderReference } from "@/lib/item-reference";

export const EvidenceOrigin = createContext<ProviderReference | undefined>(undefined);

export function useEvidenceGlyph(source: EvidenceSourceDef) {
	const reference = use(EvidenceOrigin);
	const kind = source.workKind;
	const provider =
		isAvailableReference(reference) &&
		kind !== undefined &&
		reference.kind.split(".")[0] === kind.split(".")[0]
			? reference.origin.provider
			: undefined;
	const Glyph = useWorkGlyph(kind ?? "", provider);
	return provider === undefined ? source.icon : Glyph;
}
