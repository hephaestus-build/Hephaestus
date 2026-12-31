import { BucketBars } from "@/components/patterns/metrics/BucketBars";
import { StatTile } from "@/components/patterns/metrics/StatTile";
import type { DateSpan } from "@/components/patterns/metrics/time-buckets";
import { InlineLink } from "@/components/ui/inline-link";
import { byProvider, useWorkGlyph } from "@/integrations/registry";
import { formatUtcShortDay } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";

import type { OverviewLinks, OverviewMeasure, OverviewOpenWork } from "./work-overview";

export interface OverviewToolCardsProps extends Pick<OverviewLinks, "listLink" | "chartLink"> {
	/** The counts of the period. A tool with no count above zero has no card. */
	measures: readonly OverviewMeasure[];
	/** The open requests by lane. The lane of requested reviews is a figure of its tool's card, with the name of its type. */
	openWork: readonly OverviewOpenWork[];
	/** The days that the server counted, for the days under a chart. */
	span: DateSpan | undefined;
}

/** The lane of the open requests that wait for a review, by its key in the counts of work. */
const REVIEW_LANE = "review";

const lowerFirst = (text: string) => `${text.charAt(0).toLowerCase()}${text.slice(1)}`;

/**
 * One card per connected tool, each with the tool's own counts of the period: the first count
 * large over its chart by day, the others in one line, and the latest day with a count. The cards
 * of a row have one height and one header, and their charts stand on one line at the end of the
 * card. The cards stand in the order of the registry of the tools, never in an order of their
 * counts. They share the width of their container: as many in a row as fit. The name of the tool opens the detail of its counts. No card adds two
 * counts, and no card stands for a tool without a count.
 */
export function OverviewToolCards({
	measures,
	openWork,
	span,
	listLink,
	chartLink,
}: OverviewToolCardsProps) {
	const counted = measures.filter(({ total }) => total > 0);
	const registered = [...byProvider.keys()];
	const place = (provider: string) =>
		registered.includes(provider) ? registered.indexOf(provider) : registered.length;
	const tools = [...new Set(counted.map(({ provider }) => provider))].sort(
		(a, b) => place(a) - place(b),
	);
	return (
		<div className="grid grid-cols-[repeat(auto-fit,minmax(12rem,1fr))] gap-4">
			{tools.map((provider) => (
				<ToolCard
					key={provider}
					provider={provider}
					measures={counted.filter((measure) => measure.provider === provider)}
					waiting={openWork
						.filter((type) => type.provider === provider)
						.flatMap(({ title, lanes }) =>
							lanes
								.filter(({ key }) => key === REVIEW_LANE)
								.map((lane) => ({ ...lane, label: `${title} with ${lowerFirst(lane.label)}` })),
						)}
					span={span}
					listLink={listLink}
					chartLink={chartLink}
				/>
			))}
		</div>
	);
}

interface ToolCardProps extends Pick<OverviewToolCardsProps, "span" | "listLink" | "chartLink"> {
	provider: string;
	measures: readonly OverviewMeasure[];
	waiting: OverviewOpenWork["lanes"];
}

function ToolCard({ provider, measures, waiting, span, listLink, chartLink }: ToolCardProps) {
	const Icon = useWorkGlyph("tool", provider);
	const [first, ...others] = measures;
	if (first === undefined) {
		return null;
	}
	const latest = [...first.buckets].reverse().find(({ count }) => (count ?? 0) > 0);
	const figures = [
		...others.map(({ key, label, total, query }) => ({ key, label, count: total, query })),
		...waiting.map(({ key, label, count, items, query }) => ({
			key: `lane:${key}`,
			label,
			count: count ?? items.length,
			query,
		})),
	];
	return (
		<StatTile
			icon={<Icon aria-hidden className="size-4 shrink-0" />}
			title={
				<InlineLink tone="inherit" render={chartLink?.("measures", provider)}>
					{byProvider.get(provider)?.name ?? provider}
				</InlineLink>
			}
			value={
				<InlineLink
					tone="inherit"
					render={first.query === undefined ? undefined : listLink?.(first.query)}
				>
					{formatNumber(first.total)}
				</InlineLink>
			}
			qualifier={lowerFirst(first.label)}
			detail={
				<div className="space-y-0.5 text-sm text-muted-foreground">
					{figures.length > 0 && (
						<p className="flex flex-wrap gap-x-3">
							{figures.map(({ key, label, count, query }) => (
								<span key={key}>
									<InlineLink
										tone="inherit"
										render={query === undefined || count === 0 ? undefined : listLink?.(query)}
									>
										<span className="font-medium text-foreground tabular-nums">
											{formatNumber(count)}
										</span>
									</InlineLink>{" "}
									{lowerFirst(label)}
								</span>
							))}
						</p>
					)}
					{latest !== undefined && (
						<p>
							Latest on {formatUtcShortDay(new Date(latest.start))}:{" "}
							{formatNumber(latest.count ?? 0)}
						</p>
					)}
				</div>
			}
		>
			{/* The cards of a row have one height: the room that differs lies over the chart. */}
			<div className="mt-auto">
				<BucketBars
					rows={first.buckets}
					bucket={first.bucket}
					span={span}
					name={first.label}
					fill="var(--color-chart-3)"
					gapsNote="over"
				/>
			</div>
		</StatTile>
	);
}
