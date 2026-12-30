import type { ActivityFacets, ProviderReference, ProviderOrigin } from "@/api/types.gen";
import { isAvailableReference } from "@/lib/item-reference";

export function activitySources(sites: readonly ProviderReference[]) {
	const sources = new Map<string, ProviderOrigin>();
	for (const site of sites) {
		if (isAvailableReference(site)) {
			sources.set(site.origin.sourceKey, site.origin);
		}
	}
	return [...sources.values()].sort((a, b) => a.sourceKey.localeCompare(b.sourceKey));
}

export function activitySelection(
	sites: readonly ProviderReference[],
	requested?: string,
	paths?: readonly string[],
	allowAll = false,
) {
	const choices = activitySources(sites);
	const canSelectAll = allowAll && choices.length > 1 && (paths?.length ?? 0) === 0;
	const all = canSelectAll && requested === undefined;
	const selected = all
		? undefined
		: (choices.find((source) => source.sourceKey === requested) ?? choices[0]);
	const scoped = selected !== undefined && choices.length > 1;
	const repo = scoped ? [`source:${selected.sourceKey}`, ...(paths ?? [])] : paths;
	const belongs = ({ reference }: { reference: ProviderReference }) =>
		isAvailableReference(reference) && reference.origin.sourceKey === selected?.sourceKey;
	function narrow(facets?: ActivityFacets) {
		if (all) {
			return { teams: [], repositories: [] };
		}
		if (!facets || !scoped) {
			return facets;
		}
		return {
			repositories: facets.repositories.filter(belongs),
			teams: facets.teams.filter(belongs),
		};
	}
	return {
		selected,
		choices,
		narrow,
		canSelectAll,
		repo: all ? undefined : repo,
	};
}
