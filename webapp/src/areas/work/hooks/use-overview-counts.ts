import { useQueries } from "@tanstack/react-query";

import { getWorkCountsOptions, getWorkDurationsOptions } from "@/api/@tanstack/react-query.gen";
import type { Tool } from "@/api/types.gen";
import { MERGE_MEASURES, mergeTimeQuery, mergeTimesOf } from "@/areas/work/overview/merge-times";
import { type CountedType, openWorkOf, openWorkQuery } from "@/areas/work/overview/open-work";
import { ITEM_KIND } from "@/lib/item-kinds";
import { capitalise } from "@/lib/text";

interface CountedPage {
	/** The tools of the workspace with their types, as the read of the tools gives them. */
	tools: readonly Tool[];
	/** The connections that the page can show, and the keys of the code connections that it reads now. */
	selection: {
		choices: readonly { provider: string; sourceKey: string }[];
		codeSources: readonly string[];
	};
	search: { team?: string; repo?: readonly string[] };
}

/**
 * The types of requests that a page counts, in the words of their tools. A count takes a type of
 * a tool: it has no team, no repository and no single connection. A page that is narrowed to one
 * of them has no such count, as the count would be wider than the page.
 */
export function countedRequestTypes({ tools, selection, search }: CountedPage): CountedType[] {
	if (search.team !== undefined || (search.repo ?? []).length > 0) {
		return [];
	}
	const read = new Set(selection.codeSources);
	const ofTool = (tool: Tool) => selection.choices.filter(({ provider }) => provider === tool.key);
	return tools
		.filter(
			(tool) =>
				ofTool(tool).length > 0 && ofTool(tool).every(({ sourceKey }) => read.has(sourceKey)),
		)
		.flatMap((tool) =>
			tool.types
				.filter(({ kind }) => kind === ITEM_KIND.pullRequest)
				.map(({ key, name, kind, statuses }) => ({
					key,
					label: capitalise(name.many),
					provider: tool.key,
					kind,
					statuses,
				})),
		);
}

/**
 * The open work of each of these types by status: one count per type, as no number adds two
 * types. A type is on the page when its count has answered. The reads go back for the one
 * failure of the page.
 */
export function useOpenWorkCounts(workspaceSlug: string, types: readonly CountedType[]) {
	const asked = types.flatMap((type) => {
		const query = openWorkQuery(type);
		return query === undefined ? [] : [{ type, query }];
	});
	const reads = useQueries({
		queries: asked.map(({ query }) => getWorkCountsOptions({ path: { workspaceSlug }, query })),
	});
	return {
		reads,
		openWork: asked.flatMap(({ type }, index) => {
			const counts = reads[index]?.data;
			const open = counts === undefined ? undefined : openWorkOf(type, counts);
			return open === undefined ? [] : [open];
		}),
	};
}

/**
 * How long the requests of each of these types that merged in these days took to their first
 * review and to their merge: one read per type and step. A type is on the page when all its
 * steps have answered, so its table never stands with half its rows. A page without days, which
 * is all of the history, asks nothing.
 */
export function useMergeTimes(
	workspaceSlug: string,
	types: readonly CountedType[],
	days: { from: string; to: string } | undefined,
) {
	const asked =
		days === undefined
			? []
			: types.flatMap((type) =>
					MERGE_MEASURES.map(({ measure }) => ({
						type,
						measure,
						query: mergeTimeQuery(type.key, days, measure),
					})),
				);
	const reads = useQueries({
		queries: asked.map(({ query }) => getWorkDurationsOptions({ path: { workspaceSlug }, query })),
	});
	return {
		reads,
		flows: types.flatMap((type) => {
			const answers = asked.flatMap((one, index) => {
				const durations = reads[index]?.data;
				return one.type === type && durations !== undefined
					? [[one.measure, durations] as const]
					: [];
			});
			const flow =
				answers.length === MERGE_MEASURES.length
					? mergeTimesOf(type, Object.fromEntries(answers))
					: undefined;
			return flow === undefined ? [] : [flow];
		}),
	};
}
