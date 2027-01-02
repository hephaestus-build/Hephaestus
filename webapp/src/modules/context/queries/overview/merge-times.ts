import type { GetWorkDurationsData, WorkDurations } from "@/api/types.gen";

import type { OverviewFlow, OverviewFlowStep } from "./work-overview";

/**
 * The steps of a request that the server measures, in the order of the rows. Each is the time
 * from the opening of a request that merged in the period.
 */
export const MERGE_MEASURES = [
	{ measure: "first-review", label: "Time to first review" },
	{ measure: "merge", label: "Time to merge" },
] as const;

export type MergeMeasure = (typeof MERGE_MEASURES)[number]["measure"];

/** What one step of the requests of one type that merged in a period asks. */
export function mergeTimeQuery(
	type: string,
	days: { from: string; to: string },
	measure: MergeMeasure,
) {
	return {
		type: [type],
		stage: "merged",
		...days,
		measure,
	} satisfies GetWorkDurationsData["query"];
}

const MS = 1000;

/**
 * The time to merge of one type from the reads of its steps. A step has the server's median, its
 * quartiles and the number of requests with the step, with the query that lists them. A step
 * that the read does not answer for this reader has no row, and a type without a row has no entry.
 */
export function mergeTimesOf(
	type: { key: string; label: string; provider: string; kind: string },
	reads: Partial<Record<MergeMeasure, Pick<WorkDurations, "groups">>>,
): OverviewFlow | undefined {
	const steps = MERGE_MEASURES.flatMap(({ measure, label }): OverviewFlowStep[] => {
		const [group] = reads[measure]?.groups ?? [];
		if (group === undefined) {
			return [];
		}
		const { median, quartiles, n } = group;
		return [
			{
				key: measure,
				label,
				count: n.count,
				query: n.query,
				typical:
					median === undefined
						? undefined
						: {
								median: median * MS,
								middle: quartiles && { q1: quartiles.lower * MS, q3: quartiles.upper * MS },
							},
			},
		];
	});
	return steps.length === 0
		? undefined
		: { key: type.key, title: type.label, provider: type.provider, kind: type.kind, steps };
}
