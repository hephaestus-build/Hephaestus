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
) {
	const choices = activitySources(sites);
	const selected = choices.find((source) => source.sourceKey === requested) ?? choices[0];
	const scoped = selected !== undefined && choices.length > 1;
	const belongs = ({ reference }: { reference: ProviderReference }) =>
		isAvailableReference(reference) && reference.origin.sourceKey === selected?.sourceKey;
	function narrow(facets?: ActivityFacets) {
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
		repo: scoped ? [`source:${selected.sourceKey}`, ...(paths ?? [])] : paths,
	};
}
