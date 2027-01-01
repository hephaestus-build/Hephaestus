import type { ProviderReference, VisibleReference } from "@/api/types.gen";

export type {
	ProviderReference,
	ProviderPlace as PlaceReference,
	VisibleReference as Visible,
	ProviderFact as Fact,
} from "@/api/types.gen";

// The public API keeps response codes open. A future code must not reveal a title or a link.
export function isAvailableReference(
	value: ProviderReference | null | undefined,
): value is VisibleReference & { availability: "AVAILABLE" } {
	return value?.availability === "AVAILABLE" && "origin" in value;
}
export function isRemovedReference(
	value: ProviderReference | null | undefined,
): value is VisibleReference & { availability: "REMOVED" } {
	return value?.availability === "REMOVED" && "origin" in value;
}
export function isVisibleReference(
	value: ProviderReference | null | undefined,
): value is VisibleReference {
	return isAvailableReference(value) || isRemovedReference(value);
}

export function refKey(to: VisibleReference) {
	return JSON.stringify([to.origin.sourceKey, to.kind, to.id]);
}
