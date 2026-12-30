import type { ActivityFacets, ProviderReference, ProviderOrigin } from "@/api/types.gen";
import { isAvailableReference } from "@/lib/item-reference";

export function activitySources(sites: readonly ProviderReference[]) {
	const sources = new Map<string, ProviderOrigin>();
	for (const site of sites) {
		if (isAvailableReference(site)) {
			const { origin, title } = site;
			const account =
				site.kind === "tool" && title !== undefined && title.trim() !== "" && title !== origin.name;
			sources.set(
				origin.sourceKey,
				account ? { ...origin, name: `${origin.name} · ${title}` } : origin,
			);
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
	const selected =
		requested === undefined ? choices[0] : choices.find((source) => source.sourceKey === requested);
	// A saved link must never reinterpret a project path on a replacement connection.
	const sourceKey = requested ?? selected?.sourceKey;
	const belongs = ({ reference }: { reference: ProviderReference }) =>
		isAvailableReference(reference) && reference.origin.sourceKey === selected?.sourceKey;
	function narrow(facets?: ActivityFacets) {
		if (!facets || sourceKey === undefined) {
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
		sourceKey,
		repo: sourceKey === undefined ? paths && [...paths] : [`source:${sourceKey}`, ...(paths ?? [])],
	};
}
