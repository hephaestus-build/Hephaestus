import { Duration } from "@/components/patterns/metrics/Duration";
import { Spark } from "@/components/patterns/metrics/Spark";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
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
 * How long a request takes to merge and which step takes the time, one table for each tool in
 * that tool's words. Two tools are never added up. Every figure is a median: one request that
 * stayed open for a year moves a mean and leaves a median where it was. A step that too few
 * requests took has no figure, never a zero.
 */
export function OverviewFlows({ flows, previous, listLink }: OverviewFlowsProps) {
	return (
		<ul className="space-y-6">
			{flows.map((flow) => (
				<li key={flow.key}>
					<Flow flow={flow} previous={previous} listLink={listLink} />
				</li>
			))}
		</ul>
	);
}

const lowerFirst = (text: string) => text.charAt(0).toLowerCase() + text.slice(1);

type Timed = Pick<OverviewFlowStep, "key" | "label" | "count" | "typical" | "query">;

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
	const rows = [...flow.steps, total];
	const longest = Math.max(1, ...rows.map((row) => row.typical?.median ?? 0));
	const counted = capitalise(flow.noun.many);
	return (
		<div className="@container space-y-2">
			<div className="flex flex-wrap items-center justify-between gap-x-6 gap-y-1">
				<p className="flex items-center gap-1.5 text-sm font-medium">
					<Icon aria-hidden className="size-4 shrink-0" />
					{flow.title}
					<span className="sr-only"> on {tool}</span>
				</p>
				{flow.weeks !== undefined && (
					<p className="flex items-center gap-2 text-xs text-muted-foreground">
						Merged per week
						<Spark
							values={flow.weeks}
							label={`Merged per week over ${formatNumber(flow.weeks.length)} weeks, at most ${formatNumber(Math.max(0, ...flow.weeks))}`}
							lastOpen
						/>
					</p>
				)}
			</div>
			{flow.merged.count === 0 ? (
				<p className="text-sm text-muted-foreground">No merged {flow.noun.many} in this period</p>
			) : (
				<Table aria-label={`Time to merge of ${flow.noun.many}`}>
					<TableHeader>
						<TableRow variant="static">
							<TableHead pinned>
								<span className="sr-only">Step</span>
							</TableHead>
							<TableHead className="hidden w-2/5 @2xl:table-cell">
								<span className="sr-only">Median as a bar</span>
							</TableHead>
							<TableHead numeric>Median</TableHead>
							<TableHead numeric className="hidden @lg:table-cell">
								Middle 50%
							</TableHead>
							<TableHead numeric>
								<span aria-hidden>Previous median</span>
								<span className="sr-only">Median for the {lowerFirst(previous)}</span>
							</TableHead>
							<TableHead numeric className="hidden @md:table-cell">
								{counted}
							</TableHead>
						</TableRow>
					</TableHeader>
					<TableBody>
						{rows.map((row) => (
							<TableRow key={row.key} variant="static">
								<TableCell pinned>
									<span className={row.key === "total" ? "font-semibold" : "font-medium"}>
										{row.label}
									</span>
								</TableCell>
								<TableCell className="hidden @2xl:table-cell">
									{row.typical !== undefined && (
										<div aria-hidden className="h-2 rounded-full bg-muted">
											<div
												className={
													row.key === "total"
														? "h-2 w-(--share) min-w-2 rounded-full bg-foreground"
														: "h-2 w-(--share) min-w-2 rounded-full bg-chart-3"
												}
												// The bar is as long as its median's share of the longest median.
												style={{
													"--share": `${Math.round((row.typical.median / longest) * 100)}%`,
												}}
											/>
										</div>
									)}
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
									{row.typical?.before === undefined ? (
										<Absent />
									) : (
										<Duration ms={row.typical.before} />
									)}
								</TableCell>
								<TableCell numeric className="hidden @md:table-cell">
									<InlineLink
										tone="count"
										render={
											row.count > 0 && row.query !== undefined ? listLink?.(row.query) : undefined
										}
									>
										{formatNumber(row.count)}
									</InlineLink>
								</TableCell>
							</TableRow>
						))}
					</TableBody>
				</Table>
			)}
		</div>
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
