import { type ReactNode, useState } from "react";

import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import {
	ActivityCalendar,
	type ActivityCalendarProps,
} from "@/components/patterns/metrics/ActivityCalendar";
import { WaitingLanes } from "@/components/patterns/metrics/WaitingLanes";
import { Section, sectionTitleVariants } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { byProvider, useWorkGlyph } from "@/integrations/registry";
import { formatDate } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";

import {
	chartTitle,
	FIRST_ROW,
	OVERVIEW_ORDER,
	type OverviewBlock,
	overviewRows,
} from "./overview-order";
import { OverviewFlows } from "./OverviewFlows";
import { OverviewMeasures } from "./OverviewMeasures";
import { OverviewNewcomers } from "./OverviewNewcomers";
import { OverviewPlaces } from "./OverviewPlaceTables";
import { OverviewReviewing } from "./OverviewReviewing";
import { OverviewToolCards } from "./OverviewToolCards";
import type {
	OverviewCoverage,
	OverviewLane,
	OverviewLinks,
	OverviewOpenWork,
	OverviewYear,
	WorkOverviewData,
} from "./work-overview";

export interface WorkOverviewProps extends OverviewLinks {
	state: PanelState<{ overview: WorkOverviewData }>;
	/** The trends of the page, among the charts behind "Show all charts". They bring their own headings. */
	trends?: ReactNode;
	/** Who owns whether all charts are open, where the page keeps it in the address. Left out, the overview keeps it. */
	charts?: { open: boolean; onOpenChange: (open: boolean) => void };
}

const WEEK_MS = 7 * 24 * 3_600_000;
const utcDay = (date: Date) => date.toISOString().slice(0, 10);

const TWO_IN_A_ROW = "grid grid-cols-1 gap-x-10 gap-y-8 @5xl:grid-cols-2 @5xl:items-start";

/**
 * The Overview of the Work page, over its table. First one card per connected tool with that
 * tool's own counts of the period, then every chart behind "Show all charts", in the fixed order
 * of `overview-order.ts`, each under the name of its tool. A chart needs what a connected tool
 * supplies (activity, states, places, steps), so the data decides which there are, and a card or
 * chart with no data takes no room. Every number and mark opens the work behind it through the
 * links that the page passes in; a link that the page does not pass is plain text. The period and
 * the filters belong to the page.
 */
export function WorkOverview({ state, trends, charts, ...links }: WorkOverviewProps) {
	const [ownOpen, setOpen] = useState(false);
	const open = charts?.open ?? ownOpen;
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
	const blocks = OVERVIEW_ORDER.filter((block) => has(block, overview, trends));
	if (blocks.length === 0) {
		return null;
	}
	const block = (key: OverviewBlock) => (
		<Block key={key} block={key} overview={overview} trends={trends} links={links} />
	);
	const tools = (overview.measures ?? []).some(({ total }) => total > 0);
	// Without a card of a tool, the first two charts stand where the cards would.
	const first = tools ? [] : blocks.slice(0, FIRST_ROW);
	const folded = overviewRows(blocks.slice(first.length));
	return (
		<Section size="lg" title="Overview" className="@container">
			<div className="space-y-8">
				<Coverage coverage={overview.coverage} listLink={links.listLink} />
				{tools && (
					<OverviewToolCards
						measures={overview.measures ?? []}
						openWork={overview.openWork ?? []}
						span={overview.period.span}
						listLink={links.listLink}
						chartLink={links.chartLink}
					/>
				)}
				{first.length === 1 && first.map((key) => block(key))}
				{first.length > 1 && <div className={TWO_IN_A_ROW}>{first.map((key) => block(key))}</div>}
				{folded.length > 0 && (
					<Collapsible
						open={open}
						onOpenChange={(next) => {
							setOpen(next);
							charts?.onOpenChange(next);
						}}
					>
						<CollapsibleSummary>
							{open ? "Show fewer charts" : "Show all charts"}
						</CollapsibleSummary>
						<CollapsibleContent>
							<div className="space-y-8 pt-6">
								{folded.map((row) =>
									row.length === 1 ? (
										row.map((key) => block(key))
									) : (
										<div key={row[0]} className={TWO_IN_A_ROW}>
											{row.map((key) => block(key))}
										</div>
									),
								)}
							</div>
						</CollapsibleContent>
					</Collapsible>
				)}
			</div>
		</Section>
	);
}

/** Whether a block has anything to show: its data, or the slot that the page filled. */
function has(block: OverviewBlock, overview: WorkOverviewData, trends: ReactNode): boolean {
	switch (block) {
		case "openRequests": {
			return (overview.openWork ?? []).length > 0;
		}
		case "flows": {
			return (overview.flows ?? []).length > 0;
		}
		case "measures": {
			return (overview.measures ?? []).some(({ total }) => total > 0);
		}
		case "reviewing": {
			return (overview.reviewing ?? []).length > 0;
		}
		case "newcomers": {
			return (overview.newcomers?.rows ?? []).length > 0;
		}
		case "places": {
			return (overview.places ?? []).length > 0;
		}
		case "years": {
			return (overview.years ?? []).length > 0;
		}
		case "trends": {
			return trends !== undefined;
		}
	}
}

interface BlockProps {
	block: OverviewBlock;
	overview: WorkOverviewData;
	trends: ReactNode;
	links: OverviewLinks;
}

/** One block under its heading, one level below "Overview". It knows its data and its links, and nothing of its place. */
function Block({ block, overview, trends, links }: BlockProps): ReactNode {
	const { listLink } = links;
	switch (block) {
		case "openRequests": {
			return <OpenRequests open={overview.openWork ?? []} links={links} />;
		}
		case "flows": {
			return (
				<Section size="md" level={3} title={<Title block="flows" links={links} />}>
					<OverviewFlows flows={overview.flows ?? []} listLink={listLink} />
				</Section>
			);
		}
		case "measures": {
			return (
				<Section size="md" level={3} title={<Title block="measures" links={links} />}>
					<OverviewMeasures
						measures={overview.measures ?? []}
						period={overview.period.label}
						previous={overview.period.previous}
						listLink={listLink}
					/>
				</Section>
			);
		}
		case "reviewing": {
			const reviewing = overview.reviewing ?? [];
			return (
				<Section size="md" level={3} title={<Title block="reviewing" links={links} />}>
					<ul className="space-y-6">
						{reviewing.map((entry) => (
							<li key={entry.key} className="space-y-2">
								<Tool provider={entry.provider} />
								<OverviewReviewing reviewing={entry} listLink={listLink} />
							</li>
						))}
					</ul>
				</Section>
			);
		}
		case "newcomers": {
			const { rows = [], total } = overview.newcomers ?? {};
			return (
				<Section
					size="md"
					level={3}
					title={<Counted title={<Title block="newcomers" links={links} />} count={rows.length} />}
				>
					<OverviewNewcomers rows={rows} total={total} {...links} />
				</Section>
			);
		}
		case "places": {
			return <OverviewPlaces tables={overview.places ?? []} {...links} />;
		}
		case "years": {
			return <Years years={overview.years ?? []} links={links} />;
		}
		case "trends": {
			return trends;
		}
	}
}

/** "Open work": the open work of each type by what it waits for, one type under the other. */
function OpenRequests({
	open,
	links,
}: {
	open: readonly OverviewOpenWork[];
	links: OverviewLinks;
}) {
	return (
		<Section size="md" level={3} title={<Title block="openRequests" links={links} />}>
			<div className="space-y-6">
				{open.map((entry) => (
					<div key={entry.key} className="space-y-2">
						<Tool provider={entry.provider} />
						<Lanes
							title={entry.title}
							lanes={entry.lanes}
							axis={entry.axis}
							total={entry.total}
							query={entry.query}
							{...links}
						/>
					</div>
				))}
			</div>
		</Section>
	);
}

/** "Year": one calendar for each type of work, under the name of its tool. */
function Years({ years, links }: { years: readonly OverviewYear[]; links: OverviewLinks }) {
	return (
		<Section size="md" level={3} title={<Title block="years" links={links} />}>
			<ul className="grid grid-cols-1 gap-x-10 gap-y-6 @5xl:grid-cols-2">
				{years.map((year) => (
					<li key={year.key} className="min-w-0 space-y-2">
						<YearOfType
							year={year}
							weekLink={(week) =>
								links.listLink?.(
									`of=activity&type=${year.key}&from=${utcDay(week)}&to=${utcDay(new Date(week.getTime() + WEEK_MS))}`,
								)
							}
						/>
					</li>
				))}
			</ul>
		</Section>
	);
}

/** One calendar under its tool and its type. Its heading is no region: two tools can both have "Issues". */
export function YearOfType({
	year,
	weekLink,
}: { year: OverviewYear } & Pick<ActivityCalendarProps, "weekLink">) {
	return (
		<>
			<Tool provider={year.provider} />
			<h4 className={sectionTitleVariants({ size: "sm" })}>{year.title}</h4>
			<ActivityCalendar
				days={year.days}
				weeks={year.weeks}
				span={year.span}
				noun={year.noun}
				weekLink={weekLink}
			/>
		</>
	);
}

/** What the numbers rest on, in one line, when that is not the complete history. */
function Coverage({
	coverage,
	listLink,
}: { coverage: OverviewCoverage | undefined } & Pick<OverviewLinks, "listLink">) {
	const { since, staleSince, incomplete } = coverage ?? {};
	const missing = incomplete !== undefined && incomplete.count > 0 ? incomplete : undefined;
	if (since === undefined && missing === undefined && staleSince === undefined) {
		return null;
	}
	return (
		<p className="flex flex-wrap items-baseline gap-x-4 gap-y-1 text-sm text-muted-foreground">
			{since !== undefined && <span>Data since {formatDate(since)}</span>}
			{missing !== undefined && (
				<InlineLink
					tone="muted"
					render={missing.query === undefined ? undefined : listLink?.(missing.query)}
				>
					{formatNumber(missing.count)} of {formatNumber(missing.of)}{" "}
					{missing.of === 1 ? missing.noun.one : missing.noun.many} not fully synced
				</InlineLink>
			)}
			{staleSince !== undefined && (
				<span>
					Last synced <RelativeTime value={staleSince} />
				</span>
			)}
		</p>
	);
}

interface LanesProps extends OverviewLinks {
	/** The type as its tool names it: "Pull requests". */
	title: string;
	lanes: readonly OverviewLane[];
	axis: string;
	/** How many are open, as the server counts them. */
	total: number;
	/** The filter of the list of all of them, behind "Show all". */
	query?: string;
}

/**
 * The open requests of one type in lanes, by their status in the tool and by the age of the
 * oldest. A lane's name opens its list, and "Show all" the list of all lanes.
 */
function Lanes({ title, lanes, axis, total: count, query, listLink }: LanesProps) {
	const all = query === undefined || count === 0 ? undefined : listLink?.(query);
	const inSentence = `${title.charAt(0).toLowerCase()}${title.slice(1)}`;
	return (
		<Section
			size="sm"
			level={4}
			title={<Counted title={title} count={count} unit="open" />}
			actions={
				all && (
					<InlineLink tone="muted" render={all}>
						Show all <span className="sr-only">{inSentence}</span>
					</InlineLink>
				)
			}
		>
			{count === 0 ? (
				<p className="text-sm text-muted-foreground">No open {inSentence}</p>
			) : (
				<WaitingLanes
					label={`Open ${inSentence}`}
					lanes={lanes}
					axisLabel={axis}
					laneLink={(lane) => listLink?.(lanes.find(({ key }) => key === lane.key)?.query ?? "")}
					compact
				/>
			)}
		</Section>
	);
}

/** A tool by its name and mark, over what is counted within it. */
export function Tool({ provider }: { provider: string }) {
	const Icon = useWorkGlyph("tool", provider);
	return (
		<p className="flex items-center gap-1.5 text-sm font-medium">
			<Icon aria-hidden className="size-4 shrink-0" />
			{byProvider.get(provider)?.name ?? provider}
		</p>
	);
}

/** The heading of a chart. It opens the detail of the chart where the page has one. */
function Title({ block, links }: { block: OverviewBlock; links: OverviewLinks }) {
	return (
		<InlineLink tone="inherit" render={links.chartLink?.(block)}>
			{chartTitle(block)}
		</InlineLink>
	);
}

function Counted({
	title,
	count,
	unit,
}: {
	title: ReactNode;
	count: number;
	unit?: string;
}): ReactNode {
	return (
		<>
			{title}
			<span className="ms-2 font-normal text-muted-foreground tabular-nums">
				{formatNumber(count)}
				{unit !== undefined && ` ${unit}`}
			</span>
		</>
	);
}

/** The overview's shape while it loads: its heading, the two charts of the first row, and the line that opens the others. */
export function WorkOverviewSkeleton() {
	return (
		<LoadingRegion label="Loading the overview…">
			<div className="@container space-y-8">
				<Skeleton className="h-7 w-28" />
				<div className={TWO_IN_A_ROW}>
					{["w-32", "w-24"].map((width) => (
						<div key={width} className="space-y-3">
							<Skeleton className={`h-6 ${width}`} />
							{Array.from({ length: 4 }, (_, index) => (
								<Skeleton key={index} className="h-9 w-full" />
							))}
						</div>
					))}
				</div>
				<Skeleton className="h-5 w-36" />
			</div>
		</LoadingRegion>
	);
}
