import { useQueries } from "@tanstack/react-query";

import { getWorkCountsOptions } from "@/api/@tanstack/react-query.gen";
import { openWorkOf, openWorkQuery } from "@/areas/work/overview/open-work";
import { byProvider } from "@/integrations/registry";
import { ITEM_KIND } from "@/lib/item-kinds";

interface CountedPage {
	/** The connections that the page can show, and the keys of the code connections that it reads now. */
	selection: {
		choices: readonly { provider: string; sourceKey: string }[];
		codeSources: readonly string[];
	};
	search: { team?: string; repo?: readonly string[] };
}

/**
 * The types of requests whose open work a page counts, as the registry of the tools names them.
 * The count takes a type of a tool: it has no team, no repository and no single connection. A
 * page that is narrowed to one of them has no count of open work, as the count would be wider
 * than the page.
 */
export function openWorkTypes({ selection, search }: CountedPage) {
	if (search.team !== undefined || (search.repo ?? []).length > 0) {
		return [];
	}
	const read = new Set(selection.codeSources);
	const tools = new Set(
		selection.choices
			.filter((source) => read.has(source.sourceKey))
			.map(({ provider }) => provider),
	);
	return [...tools]
		.filter((tool) =>
			selection.choices.every((source) => source.provider !== tool || read.has(source.sourceKey)),
		)
		.flatMap((provider) =>
			(byProvider.get(provider)?.activityMeasures ?? [])
				.filter(({ kind }) => kind === ITEM_KIND.pullRequest)
				.map(({ key, label }) => ({ key, label, provider })),
		);
}

/**
 * The open work of each of these types by status: one count per type, as no number adds two
 * types. A type is on the page when its count has answered. The reads go back for the one
 * failure of the page.
 */
export function useOpenWorkCounts(
	workspaceSlug: string,
	types: readonly { key: string; label: string; provider: string }[],
) {
	const reads = useQueries({
		queries: types.map(({ key }) =>
			getWorkCountsOptions({ path: { workspaceSlug }, query: openWorkQuery(key) }),
		),
	});
	return {
		reads,
		openWork: types.flatMap((type, index) => {
			const counts = reads[index]?.data;
			const open = counts === undefined ? undefined : openWorkOf(type, counts);
			return open === undefined ? [] : [open];
		}),
	};
}
