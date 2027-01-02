import type { Tool, WorkOverview } from "@/api/types.gen";
import { capitalise } from "@/lib/text";
import { isFirstImport } from "@/modules/context/connections/workspace-tools";

import type {
	OverviewFlow,
	OverviewGap,
	OverviewMeasure,
	OverviewOpenWork,
	OverviewReviewing,
	OverviewYear,
	WorkOverviewData,
} from "./work-overview";

export interface OverviewReads {
	/** The period as the page says it: "Last 30 days" and "Previous 30 days". */
	period: { label: string; previous: string };
	/** The counts of the period in each tool: `getWorkOverviewOptions`. */
	counts?: WorkOverview;
	/** The tools of the workspace, which name every count. */
	tools: readonly Tool[];
	/** The open requests of each type by status, as the count by status gives them. */
	openWork?: readonly OverviewOpenWork[];
	/** The time to merge of each type, as the read of the durations gives it. */
	flows?: readonly OverviewFlow[];
	/** The merged requests of each type and how many of them had a review. */
	reviewing?: readonly OverviewReviewing[];
	/** The last year of each type, as the counts by day and by week give it. */
	years?: readonly OverviewYear[];
}

type CountsOfTool = WorkOverview["tools"][number];

const typeOf = (tool: Tool | undefined, kind: string) =>
	tool?.types.find((candidate) => candidate.kind === kind);

/** The counts of one tool that have a number, in the tool's order and words. A count that the tool does not name has no row. */
export function measuresOf({ counts }: CountsOfTool, tool: Tool | undefined): OverviewMeasure[] {
	return counts.flatMap(({ total, buckets, ...count }) => {
		const type = typeOf(tool, count.type);
		const noun = tool?.activities.find(
			({ measure, itemKinds }) =>
				measure === count.activity && type !== undefined && itemKinds.includes(type.kind),
		)?.counted;
		if (
			tool === undefined ||
			type === undefined ||
			noun === undefined ||
			total === undefined ||
			buckets === undefined
		) {
			return [];
		}
		return [
			{
				key: count.key,
				provider: tool.key,
				kind: type.kind,
				noun,
				label: capitalise(noun.many),
				total,
				previous: count.before,
				bucket: count.bucket,
				buckets: buckets.map(({ start, count: held }) => ({
					start: start.getTime(),
					count: held,
				})),
				query: count.query,
			},
		];
	});
}

/** Why counts of one tool have no number: one entry per reason, with the types that it is about. */
export function gapsOf({ counts }: CountsOfTool, tool: Tool | undefined): OverviewGap[] {
	if (tool === undefined) {
		return [];
	}
	const reasons = [...new Set(counts.flatMap(({ missing }) => missing ?? []))];
	return reasons.map((reason) => ({
		provider: tool.key,
		reason,
		types: [
			...new Set(
				counts
					.filter(({ missing }) => missing === reason)
					.flatMap(({ type }) => typeOf(tool, type)?.name.many ?? []),
			),
		],
	}));
}

const filled = <Row>(rows: readonly Row[] | undefined) =>
	rows !== undefined && rows.length > 0 ? rows : undefined;

/** The overview that the reads fill. A block that no read gives is left out, so the page shows nothing for it. */
export function overviewFromReads({
	period,
	counts,
	tools,
	openWork,
	flows,
	reviewing,
	years,
}: OverviewReads): WorkOverviewData {
	const ofTools = (counts?.tools ?? []).map((counted) => ({
		counted,
		tool: tools.find(({ key }) => key === counted.tool),
	}));
	return {
		period: { ...period, span: counts && { from: counts.from, to: counts.to } },
		openWork: filled(openWork),
		flows: filled(flows),
		reviewing: filled(reviewing),
		measures: filled(ofTools.flatMap(({ counted, tool }) => measuresOf(counted, tool))),
		incompleteHistory: filled(
			// A first import has its own line over the list, which says the same.
			ofTools
				.filter(
					({ counted, tool }) =>
						counted.historyComplete === false && !(tool && isFirstImport(tool)),
				)
				.map(({ counted }) => counted.tool),
		),
		gaps: filled(ofTools.flatMap(({ counted, tool }) => gapsOf(counted, tool))),
		years: filled(years),
	};
}
