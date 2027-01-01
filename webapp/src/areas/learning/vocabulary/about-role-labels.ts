import type { PracticeDefinition } from "@/api/types.gen";

/** A role a practice's result is about, or null when the practice is about the work itself. */
export type AboutRole = NonNullable<PracticeDefinition["about"]>;

const ABOUT_ROLE_LABELS = new Map<string, string>(
	Object.entries({
		AUTHOR: "Author",
		ASSIGNEE: "Assignee",
		REVIEWER: "Reviewer",
		MERGER: "Whoever merged it",
	}),
);

/** The label of a role that the server names as text, such as the role in the target of a result. */
export function aboutRoleLabel(role: string): string {
	return ABOUT_ROLE_LABELS.get(role) ?? "Other role";
}

export function aboutLabel(about: AboutRole | null): string {
	return about === null ? "The work" : aboutRoleLabel(about);
}
