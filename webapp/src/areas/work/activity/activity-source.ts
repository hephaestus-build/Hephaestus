import type { ActivityFacets, ProviderReference, ProviderOrigin, Workspace } from "@/api/types.gen";
import { parseDetailStack } from "@/components/patterns/details/drawer/detail-stack";
import { isAvailableReference } from "@/lib/item-reference";

import { WORKSPACE_WORK_LEVEL_KINDS, type WorkSearch } from "./activity-search";

export function isWorkspaceTeam(key: string) {
	return /^(?:team|group):[1-9]\d*$/u.test(key);
}

/** A team, a repository path and a person can each occur on more than one tool. */
export function activityScope(search: WorkSearch) {
	const own = search.view === "yours";
	const details = parseDetailStack(search.detail, WORKSPACE_WORK_LEVEL_KINDS);
	const paths = own ? undefined : search.repo;
	const scoped =
		(search.team !== undefined && !isWorkspaceTeam(search.team)) ||
		(search.repo?.length ?? 0) > 0 ||
		details.some(({ kind }) => kind === "person" || kind === "activity");
	return { paths, scoped, combined: !scoped };
}

export function pageActivitySelection(
	sites: readonly ProviderReference[],
	search: WorkSearch,
	otherSites: readonly ProviderReference[] = [],
) {
	const { paths, scoped, combined } = activityScope(search);
	const selection = activitySelection(sites, search.source, paths, combined, otherSites);
	// A shared path, team or login cannot identify which installation the sender meant.
	const ambiguous = search.source === undefined && selection.choices.length > 1 && scoped;
	return { ...selection, ambiguous };
}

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
	const otherSources = others
		.filter((source) => all || source.sourceKey === selected?.sourceKey)
		.map((source) => source.sourceKey);
	const readOther = otherSources.length > 0;
	const readCode = !readOther || (all && code.length > 0);
	const codeSources = readCode
		? code
				.filter((source) => all || source.sourceKey === selected?.sourceKey)
				.map((source) => source.sourceKey)
		: [];
	const sourceKey = requested ?? selected?.sourceKey;
	const belongs = ({ reference }: { reference: ProviderReference }) =>
		isAvailableReference(reference) && reference.origin.sourceKey === selected?.sourceKey;
	const hideCodeFilters = all || !readCode;
	function hasOwnCode(workspace: Workspace) {
		if (all) {
			return code.some((site) => workspace.ownActivitySources.includes(site.sourceKey));
		}
		return sourceKey === undefined
			? workspace.hasScmIdentity
			: workspace.ownActivitySources.includes(sourceKey);
	}
	function narrow(facets?: ActivityFacets) {
		if (all || !readCode) {
			return {
				teams:
					code.length === 0
						? []
						: (facets?.teams.filter((team) => isWorkspaceTeam(team.key)) ?? []),
				repositories: [],
			};
		}
		if (!facets || sourceKey === undefined) {
			return facets;
		}
		return {
			repositories: facets.repositories.filter(belongs),
			teams: facets.teams.filter((team) => belongs(team) || isWorkspaceTeam(team.key)),
		};
	}
	const filters =
		sourceKey === undefined ? paths && [...paths] : [`source:${sourceKey}`, ...(paths ?? [])];
	const repo = hideCodeFilters ? undefined : filters;
	return {
		all,
		selected,
		choices,
		narrow,
		hideCodeFilters,
		canSelectAll,
		sourceKey,
		readCode,
		/** The code sources that the selection reads now, by key. */
		codeSources,
		hasOwnCode,
		hasCode: readCode || code.length > 0,
		readOther,
		/** The sources outside code that the selection reads now, by key. */
		otherSources,
		repo,
		// Only the two item histories and their copies accept the combined selector.
		timelineRepo: all && readCode ? ["source:*"] : repo,
	};
}
