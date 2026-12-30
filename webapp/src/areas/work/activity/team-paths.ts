import type { ActivityTeam } from "@/api/types.gen";
import { isVisibleReference } from "@/lib/item-reference";

import { describeText, referenceScope } from "@/integrations/items/ladder";
import { ambiguousKeys } from "./activity-options";

type TeamReference = Exclude<ActivityTeam["reference"], { availability: "UNAVAILABLE" }>;

export interface TeamOption {
	/** The slug, or the empty string for everyone. */
	key: string;
	/** The team's path through its parents: "Platform / Payments". */
	label: string;
	path?: TeamReference[];
}

/** Each team by its path through the teams the page shows, in path order. */
export function teamPaths(teams: readonly ActivityTeam[]): TeamOption[] {
	const repeated = ambiguousKeys(teams.map(({ key }) => key));
	const scope = referenceScope(teams.map(({ reference }) => reference));
	const bySource = new Map<string, Map<number, ActivityTeam>>();
	for (const team of teams) {
		if (!isVisibleReference(team.reference)) {
			continue;
		}
		const { sourceKey } = team.reference.origin;
		const local = bySource.get(sourceKey) ?? new Map<number, ActivityTeam>();
		local.set(team.id, team);
		bySource.set(sourceKey, local);
	}
	const pathOf = (team: ActivityTeam) => {
		const path: TeamReference[] = [];
		const seen = new Set<number>();
		let current: ActivityTeam | undefined = team;
		while (current && isVisibleReference(current.reference) && !seen.has(current.id)) {
			path.unshift(current.reference);
			seen.add(current.id);
			current =
				current.parentId === undefined
					? undefined
					: bySource.get(current.reference.origin.sourceKey)?.get(current.parentId);
		}
		return path;
	};
	return teams
		.filter(({ reference, key }) => isVisibleReference(reference) && !repeated.has(key))
		.map((team) => {
			const path = pathOf(team);
			return {
				key: team.key,
				path,
				label: path
					.map((reference) => describeText(reference, "named", undefined, scope))
					.join(" / "),
			};
		})
		.sort((a, b) => a.label.localeCompare(b.label));
}
