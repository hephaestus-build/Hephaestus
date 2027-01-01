import type { WorkspaceOnboardingLink } from "@/api/types.gen";
import { describeText, referenceScope } from "@/domain/items/ladder";
import { isAvailableReference, isVisibleReference } from "@/domain/items/item-reference";

export function onboardingNames(links: readonly WorkspaceOnboardingLink[]) {
	const scope = referenceScope(links.map((link) => link.reference));
	return ({ reference }: WorkspaceOnboardingLink) =>
		isVisibleReference(reference)
			? describeText(reference, "named", undefined, scope)
			: "Unavailable integration";
}

export function linkAvailable(link: WorkspaceOnboardingLink) {
	return link.available && isAvailableReference(link.reference);
}

/**
 * The account links still standing between a member and finished setup. A required link the
 * workspace owner broke is left out: it never holds anyone up, and the page and the route decide
 * that in one place so the Continue button and the completion request cannot disagree.
 */
export function openRequiredLinks(links: readonly WorkspaceOnboardingLink[]) {
	return requiredLinks(links).filter((link) => !link.linked);
}

/** The links the workspace requires and can offer, linked or not: one setup step each. */
export function requiredLinks(links: readonly WorkspaceOnboardingLink[]) {
	return links.filter((link) => link.required && linkAvailable(link));
}
