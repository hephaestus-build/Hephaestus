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
	const fallback = all ? undefined : choices[0];
	const selected =
		requested === undefined ? fallback : choices.find((source) => source.sourceKey === requested);
	// A saved link must never reinterpret a project path on a replacement connection.
	const sourceKey = requested ?? (choices.length > 1 ? selected?.sourceKey : undefined);
	const belongs = ({ reference }: { reference: ProviderReference }) =>
		isAvailableReference(reference) && reference.origin.sourceKey === selected?.sourceKey;
	function narrow(facets?: ActivityFacets) {
		if (all) {
			return { teams: [], repositories: [] };
		}
		if (!facets || sourceKey === undefined) {
			return facets;
		}
		return {
			repositories: facets.repositories.filter(belongs),
			teams: facets.teams.filter(belongs),
		};
	}
	const repo = sourceKey === undefined ? paths?.slice() : [`source:${sourceKey}`, ...(paths ?? [])];
	return { selected, choices, narrow, canSelectAll, sourceKey, repo: all ? undefined : repo };
}
