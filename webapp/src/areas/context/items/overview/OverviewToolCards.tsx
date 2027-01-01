import { BucketBars } from "@/components/patterns/metrics/BucketBars";
import { StatTile } from "@/components/patterns/metrics/StatTile";
import type { DateSpan } from "@/components/patterns/metrics/time-buckets";
import { InlineLink } from "@/components/ui/inline-link";
import { useWorkGlyph } from "@/domain/integrations/artwork";
import { byProvider } from "@/domain/integrations/registry";
import { formatNumber } from "@/lib/numbers";
import { andList } from "@/lib/text";

import type { Noun, OverviewGap, OverviewLinks, OverviewMeasure } from "./work-overview";

export interface OverviewToolCardsProps extends Pick<OverviewLinks, "listLink" | "chartLink"> {
	/** The counts of the period. A tool with no count above zero has no card. */
	measures: readonly OverviewMeasure[];
	/** What a tool could not count. Its card says why in one line, and never shows a zero for it. */
	gaps: readonly OverviewGap[];
	/** The tools whose history is incomplete. Each has a card that says so, also with no count above zero. */
	incompleteHistory: readonly string[];
	/** The days that the server counted, for the days under a chart. */
	span: DateSpan | undefined;
}

const GAPS: Record<OverviewGap["reason"], (types: readonly string[]) => string> = {
	UNAVAILABLE: () => "Hephaestus cannot count the activity of this tool yet",
	INCOMPLETE: () => "A connection of this tool did not answer in full, so there are no counts",
	NO_ACCESS: (types) => `You have no access to ${andList.format(types)} here`,
};

const counted = (count: number, { one, many }: Noun) => (count === 1 ? one : many);

/**
 * One card per connected tool, each with two of the tool's own counts of the period: the first
 * count large over its chart, and the second in one line. The detail behind the name of the tool
 * has every count. The cards of a row have one height and one header, and their charts stand on
 * one line at the end of the card. The cards stand in the order of the registry of the tools, never in an order of their
 * counts. They share the width of their container: as many in a row as fit. The name of the tool opens the detail of its counts. No card adds two
 * counts. A tool that could not be counted has a card that says why, and a tool with no work in the
 * period has none, unless its history is incomplete.
 */
export function OverviewToolCards({
	measures,
	gaps,
	incompleteHistory,
	span,
	listLink,
	chartLink,
}: OverviewToolCardsProps) {
	const present = measures.filter(({ total }) => total > 0);
	const registered = [...byProvider.keys()];
	const place = (provider: string) =>
		registered.includes(provider) ? registered.indexOf(provider) : registered.length;
	const tools = [
		...new Set([...[...present, ...gaps].map(({ provider }) => provider), ...incompleteHistory]),
	].sort((a, b) => place(a) - place(b));
	return (
		<div className="grid grid-cols-[repeat(auto-fit,minmax(12rem,1fr))] gap-4">
			{tools.map((provider) => (
				<ToolCard
					key={provider}
					provider={provider}
					measures={present.filter((measure) => measure.provider === provider)}
					gaps={gaps.filter((gap) => gap.provider === provider)}
					hasIncompleteHistory={incompleteHistory.includes(provider)}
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
	gaps: readonly OverviewGap[];
	hasIncompleteHistory: boolean;
}

function ToolCard({
	provider,
	measures,
	gaps,
	hasIncompleteHistory,
	span,
	listLink,
	chartLink,
}: ToolCardProps) {
	const Icon = useWorkGlyph("tool", provider);
	const name = byProvider.get(provider)?.name ?? provider;
	const [first, second] = measures;
	return (
		<StatTile
			icon={<Icon aria-hidden className="size-4 shrink-0" />}
			title={
				first === undefined ? (
					name
				) : (
					<InlineLink tone="inherit" render={chartLink?.("measures", provider)}>
						{name}
					</InlineLink>
				)
			}
			value={
				first && (
					<InlineLink tone="inherit" render={listLink?.(first.query)}>
						{formatNumber(first.total)}
					</InlineLink>
				)
			}
			qualifier={first && counted(first.total, first.noun)}
			detail={
				<div className="space-y-0.5 text-sm text-muted-foreground">
					{second !== undefined && (
						<p>
							<InlineLink tone="inherit" render={listLink?.(second.query)}>
								<span className="font-medium text-foreground tabular-nums">
									{formatNumber(second.total)}
								</span>
							</InlineLink>{" "}
							{counted(second.total, second.noun)}
						</p>
					)}
					{hasIncompleteHistory && (first !== undefined || gaps.length === 0) && (
						<p>The history of {name} is not complete, so its counts can be low.</p>
					)}
					{gaps.map(({ reason, types }) => (
						<p key={reason}>{GAPS[reason](types)}</p>
					))}
				</div>
			}
		>
			{/* The cards of a row have one height: the room that differs lies over the chart. */}
			{first && (
				<div className="mt-auto">
					<BucketBars
						rows={first.buckets}
						bucket={first.bucket}
						span={span}
						name={first.label}
						fill="var(--color-chart-3)"
					/>
				</div>
			)}
		</StatTile>
	);
}
