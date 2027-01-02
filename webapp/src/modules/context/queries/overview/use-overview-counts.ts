import { useQueries, useQuery, type UseQueryResult } from "@tanstack/react-query";

import {
	getWorkCountsOptions,
	getWorkDurationsOptions,
	getWorkOverviewOptions,
} from "@/api/@tanstack/react-query.gen";
import type { ProviderOrigin, Tool } from "@/api/types.gen";
import { ITEM_KIND } from "@/domain/items/item-kinds";
import { capitalise } from "@/lib/text";
import { periodUtcDays } from "@/modules/context/queries/activity/activity-period";
import { codeReviewsOf } from "@/modules/context/queries/overview/code-reviews";
import {
	MERGE_MEASURES,
	mergeTimeQuery,
	mergeTimesOf,
} from "@/modules/context/queries/overview/merge-times";
import type { CountedType } from "@/modules/context/queries/overview/open-work";
import type { OverviewCharts } from "@/modules/context/queries/overview/WorkOverview";
import { yearQuery, yearsOf } from "@/modules/context/queries/overview/year-calendars";
import { toolKey } from "@/modules/context/queries/work/work-address";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { readPerConnection } from "@/modules/context/queries/work/read-per-connection";

/** The types of work that a page counts, in the order and the words of their tools: those of the chosen tools, else all. */
export function countedTypes(tools: readonly Tool[], chosen?: readonly string[]): CountedType[] {
	return tools
		.filter(({ key }) => chosen === undefined || chosen.includes(toolKey(key)))
		.flatMap((tool) =>
			tool.types.map(({ name, kind, statuses }) => ({
				key: kind,
				label: capitalise(name.many),
				noun: name,
				provider: tool.key,
				kind,
				statuses,
			})),
		);
}

/**
 * The charts behind "Show all charts" as the overview takes them, with these reads of theirs. They
 * are offered when the counts of the period are here, and a page asks for them only when they are open.
 */
export function allCharts(
	{ open, onOpenChange }: Omit<OverviewCharts, "rest">,
	reads: readonly Pick<UseQueryResult, "isError" | "isPending">[],
): OverviewCharts {
	if (!open) {
		return { open, onOpenChange, rest: "unread" };
	}
	if (reads.some(({ isError }) => isError)) {
		return { open, onOpenChange, rest: "failed" };
	}
	return {
		open,
		onOpenChange,
		rest: reads.some(({ isPending }) => isPending) ? "loading" : undefined,
	};
}

/** The requests among the types of a page: the only ones that merge. */
export const requestTypesOf = (types: readonly CountedType[]) =>
	types.filter(({ kind }) => kind === ITEM_KIND.pullRequest || kind === ITEM_KIND.mergeRequest);

/**
 * What each tool of these types counted in these days, and in as many days before: one read for
 * all of them, and again when the connections of the reader change.
 */
export function usePeriodCounts(
	workspaceSlug: string,
	types: readonly CountedType[],
	days: { from: string; to: string },
	{ own, connections }: { own: boolean; connections: readonly ProviderOrigin[] },
) {
	const tool = [...new Set(types.map(({ provider }) => toolKey(provider)))];
	const asked = tool.length > 0;
	const options = getWorkOverviewOptions({
		path: { workspaceSlug },
		query: {
			tool,
			person: own ? ["me"] : undefined,
			from: days.from,
			to: days.to,
			// The page has its own list of the work, so it asks for the shortest one here.
			size: 1,
		},
	});
	const read = useQuery({
		...options,
		queryKeyHashFn: readPerConnection(connections.map(({ sourceKey }) => sourceKey)),
		enabled: asked,
	});
	useQueryReadRefusal(options.queryKey, read.isError, read.error);
	return { reads: asked ? [read] : [], counts: asked ? read.data : undefined };
}

/**
 * The requests of each of these types that merged in these days: how long they took to their first
 * review and to their merge, and how many of them had a review. One read per type and step serves
 * both charts. A type is on the page when all its steps have answered, so its table never stands
 * with half its rows.
 */
export function useMergedRequests(
	workspaceSlug: string,
	types: readonly CountedType[],
	days: { from: string; to: string },
) {
	const asked = types.flatMap((type) =>
		MERGE_MEASURES.map(({ measure }) => ({
			type,
			measure,
			query: mergeTimeQuery(type.key, days, measure),
		})),
	);
	const reads = useQueries({
		queries: asked.map(({ query }) => getWorkDurationsOptions({ path: { workspaceSlug }, query })),
	});
	const answered = types.flatMap((type) => {
		const answers = asked.flatMap((one, index) => {
			const durations = reads[index]?.data;
			return one.type === type && durations !== undefined
				? [[one.measure, durations] as const]
				: [];
		});
		return answers.length === MERGE_MEASURES.length ? [{ type, answers: new Map(answers) }] : [];
	});
	return {
		reads,
		flows: answered.flatMap(
			({ type, answers }) => mergeTimesOf(type, Object.fromEntries(answers)) ?? [],
		),
		reviewing: answered.flatMap(
			({ type, answers }) =>
				codeReviewsOf(
					type,
					answers.get("merge")?.groups[0]?.n,
					answers.get("first-review")?.groups[0]?.n,
				) ?? [],
		),
	};
}

/**
 * The last year of each of these types: one count for the weeks and the days of all of them. The
 * days are the reader's own on the reader's own page. It counts the last year, whatever period the
 * page counts.
 */
export function useYears(
	workspaceSlug: string,
	types: readonly CountedType[],
	{ own, today }: { own: boolean; today: Date },
) {
	const days = periodUtcDays({ kind: "preset", preset: "1y" }, today);
	const tools = [...new Set(types.map(({ provider }) => toolKey(provider)))];
	const asked = tools.length > 0;
	const read = useQuery({
		...getWorkCountsOptions({
			path: { workspaceSlug },
			query: yearQuery(tools, { days, own }),
		}),
		enabled: asked,
	});
	return {
		reads: asked ? [read] : [],
		years: asked && read.data ? yearsOf(types, read.data) : [],
	};
}
