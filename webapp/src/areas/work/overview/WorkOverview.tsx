import type { ReactNode } from "react";

import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { ActivityCalendar } from "@/components/patterns/metrics/ActivityCalendar";
import { MilestoneTimeline } from "@/components/patterns/metrics/MilestoneTimeline";
import { WaitingLanes } from "@/components/patterns/metrics/WaitingLanes";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { byProvider, useWorkGlyph } from "@/integrations/registry";
import { formatDate } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";

import { OverviewAttention, OverviewSinceLine } from "./OverviewAttention";
import { OverviewFlows } from "./OverviewFlows";
import { OverviewMeasures } from "./OverviewMeasures";
import { OverviewNewcomers } from "./OverviewNewcomers";
import { OverviewPlaces } from "./OverviewPlaceTables";
import { OverviewPractices } from "./OverviewPractices";
import { OverviewReviewing } from "./OverviewReviewing";
import { OverviewWork } from "./OverviewWork";
import type {
	OverviewCoverage,
	OverviewLinks,
	OverviewOpenWork,
	OverviewReleases,
	WorkOverviewData,
} from "./work-overview";

export interface WorkOverviewProps extends OverviewLinks {
	state: PanelState<{ overview: WorkOverviewData }>;
	/**
	 * `page` for the Overview tab and for the own page of a repository, team or channel; `level`
	 * for the first block of one in the drawer stack, which keeps what is open and how long a
	 * merge takes and leaves the rest to the page.
	 */
	density?: "page" | "level";
	/** The table of people of the page that holds the overview. It gets the heading "People". */
	people?: ReactNode;
	/** What the page puts under the first blocks: at density `level`, its own rows of work. */
	children?: ReactNode;
}

const WEEK_MS = 7 * 24 * 3_600_000;
const utcDay = (date: Date) => date.toISOString().slice(0, 10);

const TWO_COLUMNS =
	"flex flex-col gap-x-10 gap-y-8 @5xl:grid @5xl:grid-cols-[minmax(0,2fr)_minmax(0,1fr)] @5xl:items-start";
/** One column of the two. On a narrow surface it dissolves, so the blocks keep one reading order. */
const COLUMN = "contents @5xl:block @5xl:min-w-0 @5xl:space-y-8";

/**
 * The overview of a workspace, a repository, a team or a channel: one component, and the data
 * decides which blocks it has. It reads from top to bottom: what needs the reader and what
 * happened since the last visit, who works on what, what is open and for how long and how long a
 * merge takes beside code reviews, new contributors and the counts of each tool, then what the
 * reviews of Hephaestus found, releases, the year, and the repositories and channels.
 * Every number and every mark opens the work behind it through the links that the page passes
 * in. It renders no header, no picker and no drawer of its own.
 */
export function WorkOverview({
	state,
	density = "page",
	people,
	children,
	...links
}: WorkOverviewProps) {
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
	const { listLink } = links;
	const attention = page ? (overview.attention ?? []) : [];
	const since = page ? overview.since : undefined;
	let attentionCount = 0;
	for (const entry of attention) {
		attentionCount += entry.count;
	}
	const practices =
		page && overview.practices !== undefined && overview.practices.rows.length > 0
			? overview.practices
			: undefined;
	const problemCount = openProblems(practices);
	return (
		<div className="@container space-y-8">
			<Period label={overview.period.label} coverage={overview.coverage} listLink={listLink} />
			{(attention.length > 0 || since !== undefined) && (
				<div className="flex flex-wrap items-end gap-x-10 gap-y-4">
					{attention.length > 0 && (
						<Section
							size={size}
							className="w-full @4xl:w-auto"
							title={<Counted title="Needs your attention" count={attentionCount} />}
						>
							<OverviewAttention attention={attention} listLink={listLink} />
						</Section>
					)}
					{since !== undefined && (
						<div className="min-w-0 flex-1 basis-full @4xl:basis-0 @4xl:pb-3.5">
							<OverviewSinceLine since={since} listLink={listLink} />
						</div>
					)}
				</div>
			)}
			{page && people !== undefined && (
				<Section size={size} title="People">
					{people}
				</Section>
			)}
			<Columns overview={overview} page={page} size={size} {...links} />
			{practices !== undefined && (
				<Section
					size={size}
					title={
						<Counted
							title="Review results"
							count={problemCount}
							unit={problemCount === 1 ? "open problem" : "open problems"}
						/>
					}
				>
					<OverviewPractices
						practices={practices}
						previous={overview.period.previous}
						problemsLink={links.problemsLink}
						itemLink={links.itemLink}
					/>
				</Section>
			)}
			{children}
			{page && overview.releases && overview.releases.milestones.length > 0 && (
				<Releases releases={overview.releases} size={size} listLink={listLink} />
			)}
			{page && overview.years && overview.years.tools.length > 0 && (
				<Section size={size} title={overview.years.title}>
					<ul className="grid gap-x-10 gap-y-6 @5xl:grid-cols-2">
						{overview.years.tools.map((year) => (
							<li key={year.key} className="min-w-0 space-y-2">
								{overview.years !== undefined && overview.years.tools.length > 1 && (
									<Tool provider={year.provider} />
								)}
								<ActivityCalendar
									days={year.days}
									span={year.span}
									noun={year.noun}
									marks={year.marks}
									weekLink={(week) =>
										listLink?.(
											`tool=${year.provider.toLowerCase()}&from=${utcDay(week)}&to=${utcDay(new Date(week.getTime() + WEEK_MS))}`,
										)
									}
								/>
							</li>
						))}
					</ul>
				</Section>
			)}
			{overview.places !== undefined && <OverviewPlaces tables={overview.places} {...links} />}
		</div>
	);
}

type Size = "lg" | "md";

function openProblems(practices: WorkOverviewData["practices"]): number {
	let count = 0;
	for (const row of practices?.rows ?? []) {
		count += row.elsewhere;
		for (const open of Object.values(row.open)) {
			count += open;
		}
	}
	return count;
}

/**
 * The blocks that stand in two columns on a wide surface: what is open and the time to merge
 * beside code reviews, new contributors and the other counts. A side that has nothing gives its
 * room to the other.
 */
function Columns({
	overview,
	page,
	size,
	...links
}: { overview: WorkOverviewData; page: boolean; size: Size } & OverviewLinks) {
	const { listLink } = links;
	const flows = overview.flows ?? [];
	const openWork = overview.openWork ?? [];
	const reviewing = page ? (overview.reviewing ?? []) : [];
	const newcomers =
		page && overview.newcomers !== undefined && overview.newcomers.rows.length > 0
			? overview.newcomers
			: undefined;
	const counted = page ? (overview.measures ?? []) : [];
	const measures = counted.some(({ total }) => total > 0) ? counted : [];
	const main = openWork.length > 0 || flows.length > 0;
	const side = reviewing.length > 0 || newcomers !== undefined || measures.length > 0;
	if (!main && !side) {
		return null;
	}
	const both = main && side;
	const column = both ? COLUMN : "space-y-8";
	return (
		<div className={both ? TWO_COLUMNS : undefined}>
			{main && (
				<div className={column}>
					{openWork.map((open) => (
						<OpenWork key={open.key} open={open} size={size} {...links} />
					))}
					{flows.length > 0 && (
						<Section size={size} title="Time to merge">
							<OverviewFlows
								flows={flows}
								previous={overview.period.previous}
								listLink={listLink}
							/>
						</Section>
					)}
				</div>
			)}
			{side && (
				<div className={column}>
					{reviewing.length > 0 && (
						<Section size={size} title="Code reviews">
							<ul className="space-y-6">
								{reviewing.map((entry) => (
									<li key={entry.key} className="space-y-2">
										{reviewing.length > 1 && <Tool provider={entry.provider} />}
										<OverviewReviewing reviewing={entry} listLink={listLink} />
									</li>
								))}
							</ul>
						</Section>
					)}
					{newcomers !== undefined && (
						<Section
							size={size}
							title={<Counted title="New contributors" count={newcomers.rows.length} />}
						>
							<OverviewNewcomers rows={newcomers.rows} total={newcomers.total} {...links} />
						</Section>
					)}
					{measures.length > 0 && (
						<Section size={size} title="Activity">
							<OverviewMeasures
								measures={measures}
								period={overview.period.label}
								previous={overview.period.previous}
								listLink={listLink}
							/>
						</Section>
					)}
				</div>
			)}
		</div>
	);
}

function Releases({
	releases,
	size,
	listLink,
}: { releases: OverviewReleases; size: Size } & Pick<OverviewLinks, "listLink">) {
	return (
		<Section size={size} title={<Counted title="Releases" count={releases.milestones.length} />}>
			<div className="@container space-y-2">
				<MilestoneTimeline
					milestones={releases.milestones}
					span={releases.span}
					milestoneLink={(milestone) => listLink?.(`release=${milestone.label}`)}
				/>
				{releases.next && (
					<p className="text-sm">
						<InlineLink tone="count" render={listLink?.(releases.next.query)}>
							{formatNumber(releases.next.count)}{" "}
							{releases.next.count === 1 ? releases.next.noun.one : releases.next.noun.many} merged
							since {releases.next.since}
						</InlineLink>
					</p>
				)}
			</div>
		</Section>
	);
}

/** The period of every number of the overview, once, and what the numbers rest on when that is not everything. */
function Period({
	label,
	coverage,
	listLink,
}: { label: string; coverage: OverviewCoverage | undefined } & Pick<OverviewLinks, "listLink">) {
	const incomplete = coverage?.incomplete;
	return (
		<p className="flex flex-wrap items-baseline gap-x-4 gap-y-1 text-sm text-muted-foreground">
			<span className="font-medium text-foreground">{label}</span>
			{coverage?.since !== undefined && <span>Data since {formatDate(coverage.since)}</span>}
			{incomplete !== undefined && incomplete.count > 0 && (
				<InlineLink
					tone="muted"
					render={incomplete.query === undefined ? undefined : listLink?.(incomplete.query)}
				>
					{formatNumber(incomplete.count)} of {formatNumber(incomplete.of)}{" "}
					{incomplete.of === 1 ? incomplete.noun.one : incomplete.noun.many} not fully synced
				</InlineLink>
			)}
			{coverage?.staleSince !== undefined && (
				<span>
					Last synced <RelativeTime value={coverage.staleSince} />
				</span>
			)}
		</p>
	);
}

/** The open requests of one tool by their state there and by how long they are open. */
function OpenWork({
	open,
	size,
	listLink,
	itemLink,
}: { open: OverviewOpenWork; size: Size } & OverviewLinks) {
	const items = new Map(open.lanes.flatMap((lane) => lane.items.map((item) => [item.key, item])));
	let count = 0;
	for (const lane of open.lanes) {
		count += lane.items.length;
	}
	return (
		<Section size={size} title={<Counted title={open.title} count={count} />}>
			{count === 0 ? (
				<p className="text-sm text-muted-foreground">
					No {open.title.charAt(0).toLowerCase()}
					{open.title.slice(1)}
				</p>
			) : (
				<WaitingLanes
					label={`${open.title} by status`}
					lanes={open.lanes}
					axisLabel={open.axis}
					laneLink={(lane) =>
						listLink?.(open.lanes.find(({ key }) => key === lane.key)?.query ?? "")
					}
					itemLink={(item) => itemLink?.(item.key)}
					renderItem={(item) => {
						const drawn = items.get(item.key);
						return drawn === undefined ? undefined : (
							<OverviewWork
								item={{ id: drawn.key, reference: drawn.reference, work: drawn.work }}
								itemLink={itemLink}
							/>
						);
					}}
				/>
			)}
		</Section>
	);
}

/** A tool by its name and mark, over what is counted within it. */
function Tool({ provider }: { provider: string }) {
	const Icon = useWorkGlyph("tool", provider);
	return (
		<p className="flex items-center gap-1.5 text-sm font-medium">
			<Icon aria-hidden className="size-4 shrink-0" />
			{byProvider.get(provider)?.name ?? provider}
		</p>
	);
}

function Counted({
	title,
	count,
	unit,
}: {
	title: string;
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

/** The overview's shape while it loads: the first table, the two columns, the wide blocks. */
export function WorkOverviewSkeleton() {
	return (
		<LoadingRegion label="Loading the overview…">
			<div className="@container space-y-8">
				<Skeleton className="h-5 w-28" />
				<div className="space-y-3">
					<Skeleton className="h-6 w-24" />
					{Array.from({ length: 4 }, (_, index) => (
						<Skeleton key={index} className="h-10 w-full" />
					))}
				</div>
				<div className={TWO_COLUMNS}>
					<div className="space-y-3">
						<Skeleton className="h-6 w-48" />
						{Array.from({ length: 4 }, (_, index) => (
							<Skeleton key={index} className="h-9 w-full" />
						))}
					</div>
					<div className="space-y-3">
						<Skeleton className="h-6 w-32" />
						{Array.from({ length: 4 }, (_, index) => (
							<Skeleton key={index} className="h-9 w-full" />
						))}
					</div>
				</div>
				<div className="space-y-3">
					<Skeleton className="h-6 w-64" />
					<Skeleton className="h-24 w-full" />
				</div>
			</div>
		</LoadingRegion>
	);
}
