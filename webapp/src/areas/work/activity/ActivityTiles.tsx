import { use, useId } from "react";
import { type DateSpan, deltaPhrase } from "@/components/patterns/metrics/time-buckets";
import { ActivityDetailSource, useActivityGrammar } from "./activity-grammar";
import { ActionTrends } from "./WorkspaceTrends";

import { cn } from "cn";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { STAT_TILE_GRID, StatTile, StatTileSkeleton } from "@/components/patterns/metrics/StatTile";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { FOCUS_RING } from "@/components/ui/focus";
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
import { activityCategory, type ActivityCategoryDef, tallyActions } from "./activity-kind-defs";
import { ACTIVITY_CATEGORIES, type ActivityCategory, categoryLevel } from "./activity-search";
import type { ActivityOverview } from "./activity-tally";
import { ACTIVITY_TONES } from "./activity-tones";

export interface ActivityTilesProps {
	state: ActivityOverviewState;
	onCategory?: (category: ActivityCategory) => void;
}

/**
 * One tile per kind of work, like the stat tiles of GitHub's Pulse and Apple Health's summary: the
 * headline number, its bars over the range on the tile's own scale from zero, and chips for the
 * rest. Kinds of different units never share a number or an axis. A tile opens its category's
 * level; one with nothing behind it opens nothing, since an empty list one press away is a dead end.
 */
export function ActivityTiles({ state, onCategory }: ActivityTilesProps) {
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
				{ACTIVITY_CATEGORIES.map((category) => (
					<li key={category} className="flex">
						{state.status === "ready" ? (
							<ActivityTile
								category={category}
								onCategory={onCategory}
								overview={state.overview}
								span={readSpan(state)}
								previous={state.stale ? undefined : state.previous}
							/>
						) : (
							<TileSkeleton />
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
	onCategory,
}: Pick<ActivityTilesProps, "onCategory"> & {
	category: ActivityCategory;
	overview: ActivityOverview;
	/** The span the overview was read for; none while it is the previous range's. */
	span: DateSpan | undefined;
	/** The period before, once it is in; without it the tile makes no comparison. */
	previous: PreviousPeriod | undefined;
}) {
	const descriptionId = useId();
	const source = use(ActivityDetailSource);
	const grammar = useActivityGrammar();
	const def: ActivityCategoryDef = activityCategory(category, grammar);
	const Icon = def.icon;
	const headline = def.headline.count(overview.tally);
	const chips = tallyActions(overview.tally, def.chips);
	const opens = headline > 0 || chips.length > 0;
	const delta =
		previous && deltaPhrase(headline, def.headline.count(previous.tally), previous.name);
	const card = (
		<StatTile
			variant={opens ? "interactive" : "muted"}
			icon={
				<Icon
					size={16}
					className={cn("shrink-0", opens ? ACTIVITY_TONES[def.tone] : "text-muted-foreground")}
				/>
			}
			title={def.label}
			value={formatNumber(headline)}
			qualifier={def.headline.qualifier}
			detail={delta !== undefined && <p className="text-xs text-muted-foreground">{delta}</p>}
		>
			{headline > 0 && overview.weeks.length > 0 && (
				<TileChart category={category} overview={overview} span={span} />
			)}
			{chips.length > 0 && <ActionChips actions={chips} display="labelled" />}
		</StatTile>
	);
	if (!opens) {
		return card;
	}
	const trigger = {
		"aria-describedby": descriptionId,
		className: cn("flex w-full rounded-xl text-start", FOCUS_RING),
	};
	return (
		<>
			{onCategory ? (
				<button type="button" {...trigger} onClick={() => onCategory(category)}>
					{card}
				</button>
			) : (
				<DetailStackLink
					entry={categoryLevel(category)}
					levelSearch={source === undefined ? undefined : { source }}
					{...trigger}
				>
					{card}
				</DetailStackLink>
			)}
			<span id={descriptionId} hidden>
				{[weeksSummary(overview, span, def.headline.count, def.headline.noun), delta]
					.filter((part) => part !== undefined)
					.join(". ")}
			</span>
		</>
	);
}

/**
 * The category level holds the breakdown by kind.
 */
function TileChart({
	category,
	overview,
	span,
}: {
	category: ActivityCategory;
	overview: ActivityOverview;
	span: DateSpan | undefined;
}) {
	const grammar = useActivityGrammar();
	const def: ActivityCategoryDef = activityCategory(category, grammar);
	return (
		<BucketBars
			rows={weekRows(overview.weeks, def.headline.count)}
			bucket="WEEK"
			span={span}
			name={capitalise(def.headline.qualifier ?? def.label)}
			fill={def.fill}
		/>
	);
}

/** A tile's shape while the summary loads: the title, the number, the bars and a chip. */
function TileSkeleton() {
	return (
		<StatTileSkeleton>
			<Skeleton className="h-16 w-full" />
			<Skeleton className="h-4 w-20" />
		</StatTileSkeleton>
	);
}
