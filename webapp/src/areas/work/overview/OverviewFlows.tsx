import { Duration } from "@/components/patterns/metrics/Duration";
import { Spark } from "@/components/patterns/metrics/Spark";
import { InlineLink } from "@/components/ui/inline-link";
import { Table, TableBody, TableCell, TableHead, TableRow } from "@/components/ui/table";
import { byProvider, useWorkGlyph } from "@/integrations/registry";
import { formatNumber } from "@/lib/numbers";
import { capitalise } from "@/lib/text";

import type { OverviewFlow, OverviewFlowStep, OverviewLinks } from "./work-overview";

export interface OverviewFlowsProps extends Pick<OverviewLinks, "listLink"> {
	flows: readonly OverviewFlow[];
	/** The period of the comparison: "Previous 30 days". */
	previous: string;
}

/**
 * How long a request takes to merge and which step takes the time: one table, with the rows of
 * each tool under that tool's own words, so the figures of two tools stand in the same columns
 * and are never added up. Every figure is a median: one request that stayed open for a year moves
 * a mean and leaves a median where it was. A step that too few requests took has no figure,
 * never a zero.
 */
export function OverviewFlows({ flows, previous, listLink }: OverviewFlowsProps) {
	return (
		<div className="@container">
			<Table aria-label="Time to merge">
				{flows.map((flow) => (
					<Flow key={flow.key} flow={flow} previous={previous} listLink={listLink} />
				))}
			</Table>
		</div>
	);
}

const lowerFirst = (text: string) => text.charAt(0).toLowerCase() + text.slice(1);

type Timed = Pick<OverviewFlowStep, "key" | "label" | "count" | "typical" | "query">;

/** The rows of one tool, under a row that names the tool's requests and the columns. */
function Flow({
	flow,
	previous,
	listLink,
}: { flow: OverviewFlow } & Omit<OverviewFlowsProps, "flows">) {
	const Icon = useWorkGlyph(flow.kind, flow.provider);
	const tool = byProvider.get(flow.provider)?.name ?? flow.provider;
	const total: Timed = {
		key: "total",
		label: "Time to merge",
		count: flow.merged.count,
		typical: flow.total,
		query: flow.merged.query,
	};
	const rows = flow.merged.count === 0 ? [] : [...flow.steps, total];
	const longest = Math.max(1, ...rows.map((row) => row.typical?.median ?? 0));
	return (
		<TableBody>
			<TableRow variant="static">
				<TableHead pinned scope="rowgroup">
					<span className="flex items-center justify-between gap-4">
						<span className="flex items-center gap-1.5 text-foreground">
							<Icon aria-hidden className="size-4 shrink-0" />
							{flow.title}
							<span className="sr-only"> on {tool}</span>
						</span>
						{flow.weeks !== undefined && (
							<span className="flex items-center gap-2 text-xs font-normal">
								<span className="hidden @3xl:inline">Merged per week</span>
								<Spark
									values={flow.weeks}
									label={`Merged per week over ${formatNumber(flow.weeks.length)} weeks, at most ${formatNumber(Math.max(0, ...flow.weeks))}`}
									lastOpen
								/>
							</span>
						)}
					</span>
				</TableHead>
				<TableHead numeric>Median</TableHead>
				<TableHead numeric className="hidden @lg:table-cell">
					Middle 50%
				</TableHead>
				<TableHead numeric className="whitespace-normal">
					<span aria-hidden>Previous median</span>
					<span className="sr-only">Median for the {lowerFirst(previous)}</span>
				</TableHead>
				<TableHead numeric className="hidden @md:table-cell">
					{capitalise(flow.noun.many)}
				</TableHead>
			</TableRow>
			{flow.stages !== undefined && flow.stages.length > 0 && (
				<TableRow variant="static">
					<TableCell colSpan={5}>
						<ul className="flex flex-wrap gap-x-8 gap-y-1">
							{flow.stages.map((stage) => (
								<li key={stage.key} className="flex items-baseline gap-2">
									<span className="text-muted-foreground">{stage.label}</span>
									<span className="font-semibold tabular-nums">
										<InlineLink
											tone="inherit"
											render={stage.count > 0 ? listLink?.(stage.query) : undefined}
										>
											{formatNumber(stage.count)}
										</InlineLink>
									</span>
									{stage.before !== undefined && (
										<span className="text-xs text-muted-foreground tabular-nums">
											{previous} {formatNumber(stage.before)}
										</span>
									)}
								</li>
							))}
						</ul>
					</TableCell>
				</TableRow>
			)}
			{rows.length === 0 && (
				<TableRow variant="static">
					<TableCell colSpan={5} className="text-muted-foreground">
						No merged {flow.noun.many} in this period
					</TableCell>
				</TableRow>
			)}
			{rows.map((row) => (
				<TableRow key={row.key} variant="static">
					<TableCell pinned>
						<div className="min-w-44 space-y-1.5 @3xl:min-w-72">
							<span className={row.key === "total" ? "font-semibold" : "font-medium"}>
								{row.label}
							</span>
							{row.typical !== undefined && (
								<div aria-hidden className="h-1.5 rounded-full bg-muted">
									<div
										className={
											row.key === "total"
												? "h-1.5 w-(--share) min-w-1.5 rounded-full bg-foreground"
												: "h-1.5 w-(--share) min-w-1.5 rounded-full bg-chart-3"
										}
										// The bar is as long as its median's share of the longest median of its tool.
										style={{
											"--share": `${Math.round((row.typical.median / longest) * 100)}%`,
										}}
									/>
								</div>
							)}
						</div>
					</TableCell>
					<TableCell numeric>
						{row.typical === undefined ? (
							<Absent />
						) : (
							<span className="font-semibold">
								<InlineLink
									tone="inherit"
									render={row.query === undefined ? undefined : listLink?.(row.query)}
								>
									<Duration ms={row.typical.median} />
								</InlineLink>
							</span>
						)}
					</TableCell>
					<TableCell numeric className="hidden text-muted-foreground @lg:table-cell">
						{row.typical === undefined ? (
							<Absent />
						) : (
							<>
								<Duration ms={row.typical.q1} /> – <Duration ms={row.typical.q3} />
							</>
						)}
					</TableCell>
					<TableCell numeric className="text-muted-foreground">
						{row.typical?.before === undefined ? <Absent /> : <Duration ms={row.typical.before} />}
					</TableCell>
					<TableCell numeric className="hidden @md:table-cell">
						<InlineLink
							tone="count"
							render={row.count > 0 && row.query !== undefined ? listLink?.(row.query) : undefined}
						>
							{formatNumber(row.count)}
						</InlineLink>
					</TableCell>
				</TableRow>
			))}
		</TableBody>
	);
}

/** A duration that too few requests have. It is absent, never zero. */
function Absent() {
	return (
		<span className="text-muted-foreground">
			<span aria-hidden>–</span>
			<span className="sr-only">Too few to say</span>
		</span>
	);
}
