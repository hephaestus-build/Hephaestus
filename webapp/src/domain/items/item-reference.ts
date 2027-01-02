import type { VisibleReference } from "@/api/types.gen";

export type {
	ProviderReference,
	ProviderPlace as PlaceReference,
	VisibleReference as Visible,
	ProviderFact as Fact,
} from "@/api/types.gen";

export function refKey(to: VisibleReference) {
	return JSON.stringify([to.origin.sourceKey, to.kind, to.id]);
}
