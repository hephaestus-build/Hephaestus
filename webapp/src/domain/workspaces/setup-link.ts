import type { ReactNode } from "react";

import type { WorkspaceOnboardingLink } from "@/api/types.gen";

/** An account that a member can connect during setup, with the name that its tool gives it. */
export interface SetupLink extends Pick<
	WorkspaceOnboardingLink,
	"connectionId" | "registrationId" | "teamName" | "required" | "linked" | "available"
> {
	/** False when the server no longer says which tool it was. Its requirement can still be cleared. */
	known: boolean;
	title: ReactNode;
	/** The title in words, for the name of a control. */
	name: string;
}

/**
 * The account links still standing between a member and finished setup. A required link the
 * workspace owner broke is left out: it never holds anyone up, and the page and the route decide
 * that in one place so the Continue button and the completion request cannot disagree.
 */
export function openRequiredLinks(links: readonly SetupLink[]) {
	return links.filter((link) => link.required && link.available && !link.linked);
}
