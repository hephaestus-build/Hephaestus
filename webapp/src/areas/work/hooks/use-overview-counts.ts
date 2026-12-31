import { useQueries, useQuery } from "@tanstack/react-query";

import { getWorkCountsOptions, getWorkDurationsOptions } from "@/api/@tanstack/react-query.gen";
import type { Tool } from "@/api/types.gen";
import { periodUtcDays } from "@/areas/work/activity/activity-period";
import { codeReviewsOf, mergedQuery, reviewedQuery } from "@/areas/work/overview/code-reviews";
import { MERGE_MEASURES, mergeTimeQuery, mergeTimesOf } from "@/areas/work/overview/merge-times";
import { type CountedType, openWorkOf, openWorkQuery } from "@/areas/work/overview/open-work";
import type { Noun } from "@/areas/work/overview/work-overview";
import {
	yearDaysQuery,
	yearOf,
	yearTypesOf,
	yearWeeksQuery,
} from "@/areas/work/overview/year-calendars";
import { ITEM_KIND } from "@/lib/item-kinds";
import { capitalise } from "@/lib/text";

interface CountedPage {
	/** The tools of the workspace with their types, as the read of the tools gives them. */
	tools: readonly Tool[];
	/** The connections that the page can show, and the keys of those that it reads now. */
	selection: {
		choices: readonly { provider: string; sourceKey: string }[];
		codeSources: readonly string[];
		otherSources: readonly string[];
	};
	search: { team?: string; repo?: readonly string[] };
}

/** A counted type with its tool's word for one and for many in a sentence. */
interface NamedType extends CountedType {
	noun: Noun;
}

/**
 * The types of work that a page counts, in the order and the words of their tools. A count takes a type of
 * a tool: it has no team, no repository and no single connection. A page that is narrowed to one
 * of them has no such count, as the count would be wider than the page.
 */
export function countedTypes({ tools, selection, search }: CountedPage): NamedType[] {
	if (search.team !== undefined || (search.repo ?? []).length > 0) {
		return [];
	}
	const read = new Set([...selection.codeSources, ...selection.otherSources]);
	const ofTool = (tool: Tool) => selection.choices.filter(({ provider }) => provider === tool.key);
	return tools
		.filter(
			(tool) =>
				ofTool(tool).length > 0 && ofTool(tool).every(({ sourceKey }) => read.has(sourceKey)),
		)
		.flatMap((tool) =>
			tool.types.map(({ key, name, kind, statuses }) => ({
				key,
				label: capitalise(name.many),
				noun: name,
				provider: tool.key,
				kind,
				statuses,
			})),
		);
}

/** The requests among the types of a page: the only ones that merge. */
export const requestTypesOf = (types: readonly NamedType[]) =>
	types.filter(({ kind }) => kind === ITEM_KIND.pullRequest);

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

/**
 * How many requests of each of these types merged in these days, and how many of them a person
 * reviewed: two counts per type. A page without days, which is all of the history, asks nothing.
 */
export function useCodeReviews(
	workspaceSlug: string,
	types: readonly NamedType[],
	days: { from: string; to: string } | undefined,
) {
	const reads = useQueries({
		queries: types.flatMap(({ key }) =>
			days === undefined
				? []
				: [mergedQuery(key, days), reviewedQuery(key, days)].map((query) =>
						getWorkCountsOptions({ path: { workspaceSlug }, query }),
					),
		),
	});
	return {
		reads,
		reviewing: types.flatMap((type, index) => {
			const merged = reads[index * 2]?.data;
			const reviewed = reads[index * 2 + 1]?.data;
			const entry =
				merged === undefined || reviewed === undefined
					? undefined
					: codeReviewsOf(type, merged, reviewed);
			return entry === undefined ? [] : [entry];
		}),
	};
}

/**
 * The last year of each of these types: one count for the weeks of all of them, then one for the
 * days of each type that had activity. The days are the reader's own page's when `own`. It
 * counts the last year, whatever period the page counts.
 */
export function useYears(
	workspaceSlug: string,
	types: readonly NamedType[],
	{ own, today }: { own: boolean; today: Date },
) {
	const days = periodUtcDays({ kind: "preset", preset: "1y" }, today);
	const scope = days && { days, own };
	const path = { workspaceSlug };
	const weeks = useQuery({
		...getWorkCountsOptions({
			path,
			query:
				scope &&
				yearWeeksQuery(
					types.map(({ key }) => key),
					scope,
				),
		}),
		enabled: scope !== undefined && types.length > 0,
	});
	const active = weeks.data === undefined ? [] : yearTypesOf(types, weeks.data);
	const reads = useQueries({
		queries: active.map(({ type }) =>
			getWorkCountsOptions({ path, query: scope && yearDaysQuery(type.key, scope) }),
		),
	});
	return {
		reads: types.length === 0 ? [] : [weeks, ...reads],
		years: active.flatMap((type, index) => {
			const answer = reads[index]?.data;
			const year = answer === undefined ? undefined : yearOf(type, answer);
			return year === undefined ? [] : [year];
		}),
	};
}
