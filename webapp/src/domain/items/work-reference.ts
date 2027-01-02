import type { WorkItem } from "@/api/types.gen";
import { useArtwork } from "@/domain/integrations/artwork";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";

export type ReferencedWork = Pick<WorkItem, "reference"> &
	(Pick<WorkItem, "state" | "isDraft"> | { state?: never; isDraft?: never });

/** The reference can omit the current state even when the work supplies it. */
export function useWorkReference({ reference, state, isDraft }: ReferencedWork) {
	const artwork = useArtwork(
		state && isAvailableReference(reference) ? reference.origin.provider : undefined,
	);
	if (!state || !isAvailableReference(reference)) {
		return reference;
	}
	const code = state === "OPEN" && isDraft === true ? "DRAFT" : state;
	const signal = artwork?.state?.(reference.kind, code);
	if (!signal) {
		return reference;
	}
	return {
		...reference,
		state: reference.state?.code === code ? reference.state : { code, name: signal.label },
		traits: reference.traits?.filter((trait) => trait.code !== "DRAFT"),
	};
}
