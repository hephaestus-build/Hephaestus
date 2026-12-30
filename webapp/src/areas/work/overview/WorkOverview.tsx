import type { ReactNode } from "react";

import { ActivityCalendar } from "@/components/patterns/metrics/ActivityCalendar";
import { FlowStages } from "@/components/patterns/metrics/FlowStages";
import { MilestoneTimeline } from "@/components/patterns/metrics/MilestoneTimeline";
import { WaitingLanes } from "@/components/patterns/metrics/WaitingLanes";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";

import { OverviewNewcomers } from "./OverviewNewcomers";
import { OverviewNow } from "./OverviewNow";
import { OverviewPace } from "./OverviewPace";
import { OverviewPlaces } from "./OverviewPlaces";
import { OverviewReviewing } from "./OverviewReviewing";
import { OverviewSince } from "./OverviewSince";
import type { OverviewLinks, WorkOverviewData } from "./work-overview";

export interface WorkOverviewProps extends OverviewLinks {
	state: PanelState<{ overview: WorkOverviewData }>;
	/**
	 * `page` for the first view of Work and for a place's own page; `level` for the first block of
	 * a place level in the stack, which shows fewer rows and leaves the year to the page.
	 */
	density?: "page" | "level";
}

const TWO_COLUMNS =
	"grid grid-cols-[minmax(0,1fr)] gap-x-10 gap-y-8 @5xl:grid-cols-[minmax(0,2fr)_minmax(0,1fr)]";

/**
 * The overview of one scope, a workspace or one place in it. It reads from top to bottom: what
 * needs somebody, how work flows, how much happened, then where and who. Every number and every
 * mark opens the items behind it through the links the page passes in. It renders no header, no
 * picker and no drawer of its own.
 */
export function WorkOverview({ state, density = "page", ...links }: WorkOverviewProps) {
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				title="We could not load the overview"
				error={state.error}
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	if (state.status === "loading") {
		return <WorkOverviewSkeleton />;
	}
	const { overview } = state;
	const page = density === "page";
	const size = page ? "lg" : "md";
	const { listLink, itemLink } = links;
	let waitingCount = 0;
	for (const lane of overview.waiting?.lanes ?? []) {
		waitingCount += lane.items.length;
	}
	return (
		<div className="@container space-y-8">
			{overview.since && <OverviewSince since={overview.since} listLink={listLink} />}
			{(overview.flow !== undefined ||
				overview.waiting !== undefined ||
				overview.now !== undefined) && (
				<div className={TWO_COLUMNS}>
					<div className="space-y-8">
						{overview.flow && (
							<Section size={size} title={`From opened to merged, ${overview.period.label}`}>
								<FlowStages
									label={`How ${overview.flow.noun.many} move from opened to merged`}
									noun={overview.flow.noun}
									stages={overview.flow.stages}
									steps={overview.flow.steps}
									previous={overview.period.previous}
									stageLink={(stage) => queryLink(listLink, overview.flow?.stages, stage.key)}
									stepLink={(step) => queryLink(listLink, overview.flow?.steps, step.key)}
								/>
							</Section>
						)}
						{overview.waiting && (
							<Section size={size} title={<Counted title="Waiting" count={waitingCount} />}>
								<WaitingLanes
									label="Open work by what it waits for"
									lanes={overview.waiting.lanes}
									axisLabel={overview.waiting.axis}
									laneLink={(lane) =>
										listLink?.(
											overview.waiting?.lanes.find(({ key }) => key === lane.key)?.query ?? "",
										)
									}
									itemLink={(item) => itemLink?.(item.key)}
								/>
							</Section>
						)}
					</div>
					{overview.now && overview.now.length > 0 && (
						<Section size={size} title="Now">
							<OverviewNow rows={overview.now} limit={page ? 6 : 4} {...links} />
						</Section>
					)}
				</div>
			)}
			{overview.pace && overview.pace.length > 0 && (
				<Section size={size} title={capitalised(overview.period.label)}>
					<OverviewPace
						measures={overview.pace}
						span={overview.period.span}
						previous={overview.period.previous}
						listLink={listLink}
					/>
				</Section>
			)}
			{(overview.places !== undefined ||
				overview.reviewing !== undefined ||
				overview.newcomers !== undefined) && (
				<div className={TWO_COLUMNS}>
					{overview.places && (
						<Section size={size} title="Places">
							<OverviewPlaces places={overview.places} limit={page ? undefined : 6} {...links} />
						</Section>
					)}
					<div className="space-y-8">
						{overview.reviewing && (
							<Section size={size} title="Reviews">
								<OverviewReviewing reviewing={overview.reviewing} listLink={listLink} />
							</Section>
						)}
						{overview.newcomers && overview.newcomers.rows.length > 0 && (
							<Section size={size} title="New here">
								<OverviewNewcomers
									rows={overview.newcomers.rows}
									thisYear={overview.newcomers.thisYear}
									{...links}
								/>
							</Section>
						)}
					</div>
				</div>
			)}
			{page && overview.year && (
				<Section size={size} title="The year">
					<ActivityCalendar
						days={overview.year.days}
						span={overview.year.span}
						noun={overview.year.noun}
						marks={overview.year.marks}
						weekLink={(week) => listLink?.(`week=${week.toISOString().slice(0, 10)}`)}
					/>
				</Section>
			)}
			{overview.releases && overview.releases.milestones.length > 0 && (
				<Section
					size={size}
					title="Releases"
					description={
						overview.releases.next && (
							<>
								Next:{" "}
								<InlineLink tone="count" render={listLink?.(overview.releases.next.query)}>
									{formatNumber(overview.releases.next.count)}{" "}
									{overview.releases.next.count === 1
										? overview.releases.next.noun.one
										: overview.releases.next.noun.many}
								</InlineLink>{" "}
								merged since {overview.releases.next.since}
							</>
						)
					}
				>
					<div className="@container">
						<MilestoneTimeline
							milestones={overview.releases.milestones}
							span={overview.releases.span}
							milestoneLink={(milestone) => listLink?.(`release=${milestone.label}`)}
						/>
					</div>
				</Section>
			)}
		</div>
	);
}

function queryLink(
	listLink: OverviewLinks["listLink"],
	entries: readonly { key: string; query?: string }[] | undefined,
	key: string,
) {
	const query = entries?.find((entry) => entry.key === key)?.query;
	return query === undefined ? undefined : listLink?.(query);
}

function Counted({ title, count }: { title: string; count: number }): ReactNode {
	return (
		<>
			{title}
			<span className="ms-2 font-normal text-muted-foreground tabular-nums">
				{formatNumber(count)}
			</span>
		</>
	);
}

function capitalised(words: string): string {
	return words.charAt(0).toUpperCase() + words.slice(1);
}

/** The overview's shape while it loads: the line of facts, the two first blocks, the flow, the tiles. */
export function WorkOverviewSkeleton() {
	return (
		<LoadingRegion label="Loading the overview…">
			<div className="@container space-y-8">
				<Skeleton className="h-12 w-full rounded-xl" />
				<div className={TWO_COLUMNS}>
					<div className="space-y-3">
						<Skeleton className="h-6 w-32" />
						{Array.from({ length: 4 }, (_, index) => (
							<Skeleton key={index} className="h-9 w-full" />
						))}
					</div>
					<div className="space-y-3">
						<Skeleton className="h-6 w-20" />
						{Array.from({ length: 4 }, (_, index) => (
							<Skeleton key={index} className="h-9 w-full" />
						))}
					</div>
				</div>
				<div className="space-y-3">
					<Skeleton className="h-6 w-64" />
					<Skeleton className="h-20 w-full" />
				</div>
				<div className="grid grid-cols-1 gap-3 @sm:grid-cols-2 @2xl:grid-cols-4">
					{Array.from({ length: 4 }, (_, index) => (
						<Skeleton key={index} className="h-40 w-full rounded-xl" />
					))}
				</div>
			</div>
		</LoadingRegion>
	);
}
