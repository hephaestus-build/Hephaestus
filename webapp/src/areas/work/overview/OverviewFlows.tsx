import { Duration } from "@/components/patterns/metrics/Duration";
import { InlineLink } from "@/components/ui/inline-link";
import { Table, TableBody, TableCell, TableHead, TableRow } from "@/components/ui/table";
import { useWorkGlyph } from "@/integrations/artwork";
import { byProvider } from "@/integrations/registry";
import { formatNumber } from "@/lib/numbers";

import type { OverviewFlow, OverviewLinks } from "./work-overview";

export interface OverviewFlowsProps extends Pick<OverviewLinks, "listLink"> {
	flows: readonly OverviewFlow[];
}

/**
 * How long a request that merged in the period took to its first review and to its merge: one
 * table, with the rows of each tool under that tool's own words, so the figures of two tools
 * stand in the same columns and are never added up. Every figure is a median: one request that
 * stayed open for a year moves a mean and leaves a median where it was. A step that no request
 * has shows no figure, never a zero.
 */
export function OverviewFlows({ flows, listLink }: OverviewFlowsProps) {
	return (
		<div className="@container">
			<Table aria-label="Time to merge">
				{flows.map((flow) => (
					<Flow key={flow.key} flow={flow} listLink={listLink} />
				))}
			</Table>
		</div>
	);
}

const lowerFirst = (text: string) => text.charAt(0).toLowerCase() + text.slice(1);

/** The rows of one tool, under a row that names the tool's requests and the columns. */
function Flow({ flow, listLink }: { flow: OverviewFlow } & Omit<OverviewFlowsProps, "flows">) {
	const Icon = useWorkGlyph(flow.kind, flow.provider);
	const tool = byProvider.get(flow.provider)?.name ?? flow.provider;
	const rows = flow.steps.some(({ count }) => count > 0) ? flow.steps : [];
	const last = flow.steps.at(-1)?.key;
	const longest = Math.max(1, ...rows.map((row) => row.typical?.median ?? 0));
	return (
		<TableBody>
			<TableRow variant="static">
				<TableHead pinned scope="rowgroup">
					<span className="flex items-center gap-1.5 text-foreground">
						<Icon aria-hidden className="size-4 shrink-0" />
						{flow.title}
						<span className="sr-only"> on {tool}</span>
					</span>
				</TableHead>
				<TableHead numeric>Median</TableHead>
				<TableHead numeric className="hidden @lg:table-cell">
					Middle 50%
				</TableHead>
				<TableHead numeric className="hidden @md:table-cell">
					{flow.title}
				</TableHead>
			</TableRow>
			{rows.length === 0 && (
				<TableRow variant="static">
					<TableCell colSpan={4} className="text-muted-foreground">
						No merged {lowerFirst(flow.title)} in this period
					</TableCell>
				</TableRow>
			)}
			{rows.map((row) => (
				<TableRow key={row.key} variant="static">
					<TableCell pinned>
						<div className="min-w-44 space-y-1.5 @3xl:min-w-72">
							<span className={row.key === last ? "font-semibold" : "font-medium"}>
								{row.label}
							</span>
							{row.typical !== undefined && (
								<div aria-hidden className="h-1.5 rounded-full bg-muted">
									<div
										className={
											row.key === last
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
								<InlineLink tone="inherit" render={listLink?.(row.query)}>
									<Duration ms={row.typical.median} />
								</InlineLink>
							</span>
						)}
					</TableCell>
					<TableCell numeric className="hidden text-muted-foreground @lg:table-cell">
						{row.typical?.middle === undefined ? (
							<Absent />
						) : (
							<>
								<Duration ms={row.typical.middle.q1} /> – <Duration ms={row.typical.middle.q3} />
							</>
						)}
					</TableCell>
					<TableCell numeric className="hidden @md:table-cell">
						<InlineLink tone="count" render={row.count > 0 ? listLink?.(row.query) : undefined}>
							{formatNumber(row.count)}
						</InlineLink>
					</TableCell>
				</TableRow>
			))}
		</TableBody>
	);
}

/** A duration that no request has. It is absent, never zero. */
function Absent() {
	return (
		<span className="text-muted-foreground">
			<span aria-hidden>–</span>
			<span className="sr-only">Nothing to measure</span>
		</span>
	);
}
