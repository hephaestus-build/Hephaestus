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
	otherSites: readonly ProviderReference[] = [],
) {
	const code = activitySources(sites);
	const unfiltered = allowAll && (paths?.length ?? 0) === 0;
	const others = unfiltered ? activitySources(otherSites) : [];
	const choices = [...code, ...others];
	const canSelectAll = unfiltered && choices.length > 1;
	const all = canSelectAll && requested === undefined;
	const fallback = all ? undefined : choices[0];
	const selected =
		requested === undefined ? fallback : choices.find((source) => source.sourceKey === requested);
	const readOther = others.some((source) => all || source.sourceKey === selected?.sourceKey);
	const readCode = !readOther || (all && code.length > 0);
	// A saved link must never reinterpret a project path on a replacement connection.
	const sourceKey = requested ?? (choices.length > 1 ? selected?.sourceKey : undefined);
	const belongs = ({ reference }: { reference: ProviderReference }) =>
		isAvailableReference(reference) && reference.origin.sourceKey === selected?.sourceKey;
	function narrow(facets?: ActivityFacets) {
		if (all || !readCode) {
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
	return {
		selected,
		choices,
		narrow,
		canSelectAll,
		sourceKey,
		readCode,
		readOther,
		repo: all || !readCode ? undefined : repo,
	};
}
