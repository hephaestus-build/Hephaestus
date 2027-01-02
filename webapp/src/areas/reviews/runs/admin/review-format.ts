import type { ReviewPerson } from "@/api/types.gen";
import { writeSentence, sentence, group } from "@/domain/items/phrasing";
import { isVisibleReference } from "@/domain/navigation/reference-visibility";
import { hasText } from "@/lib/text";

export function visibleIdentities(developer: ReviewPerson | null) {
	return developer?.identities.filter((identity) => isVisibleReference(identity)) ?? [];
}

export function developerLabel(developer: ReviewPerson | null): string {
	if (!developer) {
		return "Unavailable developer";
	}
	if (hasText(developer.displayName)) {
		return developer.displayName;
	}
	const identities = visibleIdentities(developer);
	return identities.length > 0 ? writeSentence(sentence(group(identities))) : "Unnamed developer";
}
