import type { Goal } from "@/api/types.gen";

/** The workspace where the person writes now. */
export interface GoalWorkspace {
	slug: string;
	name: string;
}

/** What a goal is called where the person reads it. A goal can name only an outcome. */
export const goalLabel = ({ words, outcome }: Goal) => words ?? outcome?.name ?? "";

/** Where a goal counts while the person does not let it count everywhere. */
export function goalHome({ workspace }: Pick<Goal, "workspace">) {
	if (workspace == null) {
		return "No workspace";
	}
	return workspace.name == null ? "Only a deleted workspace" : `Only ${workspace.name}`;
}
