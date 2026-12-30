import { z } from "zod";
import type { WorkspaceListItem } from "@/api/types.gen";
import { periodFromSearch } from "@/areas/work/activity/activity-period";
import { workSearchSchema } from "@/areas/work/activity/activity-search";
import { activitySources } from "@/areas/work/activity/activity-source";

const path = z
	.string()
	.min(1)
	.refine((value) => !value.startsWith("source:"));

export const personActivitySearch = workSearchSchema
	.pick({ range: true, from: true, to: true })
	.extend({
		source: z
			.union([z.string().min(1).max(128), z.number().int().positive().transform(String)])
			.optional(),
		team: z.union([z.string().min(1), z.number().transform(String)]).optional(),
		repo: z.union([path.transform((value) => [value]), z.array(path).min(1)]).optional(),
	});

export function personActivityScope(
	workspace: WorkspaceListItem,
	personId: string,
	search: z.infer<typeof personActivitySearch>,
) {
	const userId = Number(personId);
	if (!Number.isSafeInteger(userId) || userId < 1 || String(userId) !== personId) {
		return;
	}
	const choices = activitySources(workspace.activitySources);
	const origin =
		search.source === undefined && choices.length === 1
			? choices[0]
			: choices.find(({ sourceKey }) => sourceKey === search.source);
	if (!origin) {
		return;
	}
	return {
		workspaceSlug: workspace.workspaceSlug,
		userId,
		origin,
		period: periodFromSearch(search),
		team: search.team,
		repo: [`source:${origin.sourceKey}`, ...(search.repo ?? [])],
	};
}
