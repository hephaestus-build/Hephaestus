import { BucketBars } from "@/components/patterns/metrics/BucketBars";
import { StatTile } from "@/components/patterns/metrics/StatTile";
import type { DateSpan } from "@/components/patterns/metrics/time-buckets";
import { InlineLink } from "@/components/ui/inline-link";
import { useWorkGlyph } from "@/integrations/artwork";
import { byProvider } from "@/integrations/registry";
import { formatUtcShortDay } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import { andList } from "@/lib/text";

import type {
	Noun,
	OverviewGap,
	OverviewLinks,
	OverviewMeasure,
	OverviewOpenWork,
} from "./work-overview";

export interface OverviewToolCardsProps extends Pick<OverviewLinks, "listLink" | "chartLink"> {
	/** The counts of the period. A tool with no count above zero has no card. */
	measures: readonly OverviewMeasure[];
	/** What a tool could not count. Its card says why in one line, and never shows a zero for it. */
	gaps: readonly OverviewGap[];
	/** The tools whose history is incomplete. Each has a card that says so, also with no count above zero. */
	incompleteHistory: readonly string[];
	/** The open requests by lane. The lane of requested reviews is a figure of its tool's card, with the name of its type. */
	openWork: readonly OverviewOpenWork[];
	/** The days that the server counted, for the days under a chart. */
	span: DateSpan | undefined;
}

/** The lane of the open requests that wait for a review, by its key in the counts of work. */
const REVIEW_LANE = "review";

/** How many more counts a card has beside its first one. "Activity" has all of them. */
const MORE_COUNTS = 3;

const GAPS: Record<OverviewGap["reason"], (types: readonly string[]) => string> = {
	UNAVAILABLE: () => "Hephaestus cannot count the activity of this tool yet",
	INCOMPLETE: () => "A connection of this tool did not answer in full, so there are no counts",
	NO_ACCESS: (types) => `You have no access to ${andList.format(types)} here`,
};

const counted = (count: number, { one, many }: Noun) => (count === 1 ? one : many);
const lowerFirst = (text: string) => `${text.charAt(0).toLowerCase()}${text.slice(1)}`;

/**
 * One card per connected tool, each with the tool's own counts of the period: the first count
 * large over its chart, a few others in one line, and the latest day or week with a count. The cards
 * of a row have one height and one header, and their charts stand on one line at the end of the
 * card. The cards stand in the order of the registry of the tools, never in an order of their
 * counts. They share the width of their container: as many in a row as fit. The name of the tool opens the detail of its counts. No card adds two
 * counts. A tool that could not be counted has a card that says why, and a tool with no work in the
 * period has none, unless its history is incomplete.
 */
export function OverviewToolCards({
	measures,
	gaps,
	incompleteHistory,
	openWork,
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
					waiting={openWork
						.filter((type) => type.provider === provider)
						.flatMap(({ noun, lanes }) =>
							lanes
								.filter(({ key }) => key === REVIEW_LANE)
								.map(({ key, label, count, query }) => ({
									key: `lane:${key}`,
									count,
									query,
									noun: `${counted(count, noun)} with ${lowerFirst(label)}`,
								})),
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
	gaps: readonly OverviewGap[];
	hasIncompleteHistory: boolean;
	waiting: readonly { key: string; count: number; query: string; noun: string }[];
}

function ToolCard({
	provider,
	measures,
	gaps,
	hasIncompleteHistory,
	waiting,
	span,
	listLink,
	chartLink,
}: ToolCardProps) {
	const Icon = useWorkGlyph("tool", provider);
	const name = byProvider.get(provider)?.name ?? provider;
	const [first, ...others] = measures;
	const latest = first && [...first.buckets].reverse().find(({ count }) => count > 0);
	const figures = [
		...others.slice(0, MORE_COUNTS).map(({ key, noun, total, query }) => ({
			key,
			count: total,
			query,
			noun: counted(total, noun),
		})),
		...waiting,
	];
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
					{first !== undefined && figures.length > 0 && (
						<p className="flex flex-wrap gap-x-3">
							{figures.map(({ key, noun, count, query }) => (
								<span key={key}>
									<InlineLink tone="inherit" render={count === 0 ? undefined : listLink?.(query)}>
										<span className="font-medium text-foreground tabular-nums">
											{formatNumber(count)}
										</span>
									</InlineLink>{" "}
									{noun}
								</span>
							))}
						</p>
					)}
					{first !== undefined && latest !== undefined && (
						<p>
							Latest {first.bucket === "WEEK" ? "in the week from" : "on"}{" "}
							{formatUtcShortDay(new Date(latest.start))}: {formatNumber(latest.count)}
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
