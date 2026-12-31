import { type DateSpan, deltaPhrase } from "@/components/patterns/metrics/time-buckets";
import { useActivityGrammar } from "./activity-grammar";
import { ActionTrends } from "./WorkspaceTrends";

import { cn } from "cn";
import { STAT_TILE_GRID, StatTile, StatTileSkeleton } from "@/components/patterns/metrics/StatTile";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Skeleton } from "@/components/ui/skeleton";
import { formatNumber } from "@/lib/numbers";
import { capitalise } from "@/lib/text";

import { BucketBars } from "@/components/patterns/metrics/BucketBars";
import { ActionChips } from "./ActionChip";
import {
	type ActivityOverviewState,
	type PreviousPeriod,
	readSpan,
	weekRows,
	weeksSummary,
} from "./activity-buckets";
import { activityTile, tallyActions } from "./activity-kind-defs";
import { ACTIVITY_CATEGORIES, type ActivityCategory } from "./activity-search";
import type { ActivityOverview } from "./activity-tally";
import { ACTIVITY_TONES } from "./activity-tones";

export interface ActivityTilesProps {
	state: ActivityOverviewState;
	/** The page counts the requests elsewhere: no tile of them, and no block of them in the trend under the tiles. */
	hideRequests?: boolean;
}

/**
 * One tile per kind of work, like the stat tiles of GitHub's Pulse and Apple Health's summary: the
 * headline number, its bars over the range on the tile's own scale from zero, and chips for the
 * rest. Kinds of different units never share a number or an axis.
 */
export function ActivityTiles({ state, hideRequests = false }: ActivityTilesProps) {
	const categories = hideRequests
		? ACTIVITY_CATEGORIES.filter((category) => category !== "pull-requests")
		: ACTIVITY_CATEGORIES;
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="We could not load the summary"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	return (
		<div className="@container space-y-6">
			<ul
				aria-busy={isBusy(state) || undefined}
				className={STAT_TILE_GRID}
				data-stale={state.status === "ready" && state.stale}
			>
				{categories.map((category) => (
					<li key={category} className="flex">
						{state.status === "ready" ? (
							<ActivityTile
								category={category}
								overview={state.overview}
								span={readSpan(state)}
								previous={state.stale ? undefined : state.previous}
							/>
						) : (
							<ActivityTileSkeleton />
						)}
					</li>
				))}
			</ul>
			{isBusy(state) && <span className="sr-only">Loading the summary…</span>}
			{state.status === "ready" &&
				!state.stale &&
				state.overview.actionSeries !== undefined &&
				state.overview.actionSeries.weeks.length > 0 && (
					<ActionTrends
						key={state.span.from.getTime()}
						series={state.overview.actionSeries}
						span={state.span}
						personal={{ tally: state.overview.tally, previous: state.previous }}
						hideRequests={hideRequests}
					/>
				)}
		</div>
	);
}

function isBusy(state: ActivityOverviewState): boolean {
	return state.status === "loading" || (state.status === "ready" && state.stale);
}

function ActivityTile({
	category,
	overview,
	span,
	previous,
}: {
	category: ActivityCategory;
	overview: ActivityOverview;
	/** The span the overview was read for; none while it is the previous range's. */
	span: DateSpan | undefined;
	/** The period before, once it is in; without it the tile makes no comparison. */
	previous: PreviousPeriod | undefined;
}) {
	const grammar = useActivityGrammar();
	const def = activityTile(category, grammar);
	const Icon = def.icon;
	const headline = def.headline.count(overview.tally);
	const chips = tallyActions(overview.tally, def.chips);
	const active = headline > 0 || chips.length > 0;
	const delta =
		previous && deltaPhrase(headline, def.headline.count(previous.tally), previous.name);
	return (
		<StatTile
			variant={active ? undefined : "muted"}
			icon={
				<Icon
					size={16}
					className={cn(
						"shrink-0",
						active ? (def.ink ?? ACTIVITY_TONES[def.tone]) : "text-muted-foreground",
					)}
				/>
			}
			title={def.label}
			value={formatNumber(headline)}
			qualifier={def.headline.qualifier}
			detail={delta !== undefined && <p className="text-xs text-muted-foreground">{delta}</p>}
		>
			{headline > 0 && overview.weeks.length > 0 && (
				<TileChart def={def} overview={overview} span={span} />
			)}
			{chips.length > 0 && <ActionChips actions={chips} display="labelled" />}
			{active && (
				<span className="sr-only">
					{weeksSummary(overview, span, def.headline.count, def.headline.noun)}
				</span>
			)}
		</StatTile>
	);
}

function TileChart({
	def,
	overview,
	span,
}: {
	def: ReturnType<typeof activityTile>;
	overview: ActivityOverview;
	span: DateSpan | undefined;
}) {
	return (
		<div className={def.ink}>
			<BucketBars
				rows={weekRows(overview.weeks, def.headline.count)}
				bucket="WEEK"
				span={span}
				name={capitalise(def.headline.qualifier ?? def.label)}
				fill={def.ink === undefined ? def.fill : "currentColor"}
			/>
		</div>
	);
}

/** A tile's shape while the summary loads: the title, the number, the bars and a chip. */
function ActivityTileSkeleton() {
	return (
		<StatTileSkeleton>
			<Skeleton className="h-16 w-full" />
			<Skeleton className="h-4 w-20" />
		</StatTileSkeleton>
	);
}
