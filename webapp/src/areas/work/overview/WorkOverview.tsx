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

import {
	OVERVIEW_ORDER,
	type OverviewBlock,
	type OverviewView,
	overviewRows,
} from "./overview-order";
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
	OverviewLane,
	OverviewLinks,
	OverviewOpenWork,
	OverviewReleases,
	WorkOverviewData,
} from "./work-overview";

export interface WorkOverviewProps extends OverviewLinks {
	state: PanelState<{ overview: WorkOverviewData }>;
	/**
	 * Which list of `overview-order.ts` the blocks follow: the workspace, the reader's own work, or
	 * `level` for the first block of a repository, team or channel in the drawer stack.
	 */
	view?: OverviewView;
	/** The short list of people, about eight rows with a link to all. It gets the heading "Active people". */
	people?: ReactNode;
	/** The complete table of people. It gets the heading "People". */
	allPeople?: ReactNode;
	/** The page's own list of open work. It brings its own heading. */
	openWork?: ReactNode;
	/** The trends of the page. They bring their own heading. */
	trends?: ReactNode;
}

type Slots = Pick<WorkOverviewProps, "people" | "allPeople" | "openWork" | "trends">;

const WEEK_MS = 7 * 24 * 3_600_000;
const utcDay = (date: Date) => date.toISOString().slice(0, 10);

const TWO_IN_A_ROW = "grid grid-cols-1 gap-x-10 gap-y-8 @5xl:grid-cols-2 @5xl:items-start";
const THREE_IN_A_ROW = "grid grid-cols-1 gap-x-10 gap-y-8 @5xl:grid-cols-3 @5xl:items-start";

/**
 * The overview of a workspace, of the reader's own work, or of a repository, a team or a
 * channel: one component, and the data decides which blocks it has. `overview-order.ts` decides
 * their order. Every number and every mark opens the work behind it through the links that the
 * page passes in; a link that the page does not pass is plain text. It renders no header, no
 * picker and no drawer of its own.
 */
export function WorkOverview({
	state,
	view = "workspace",
	people,
	allPeople,
	openWork,
	trends,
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
	const slots = { people, allPeople, openWork, trends };
	const size = view === "level" ? "md" : "lg";
	const rows = overviewRows(OVERVIEW_ORDER[view].filter((block) => has(block, overview, slots)));
	return (
		<div className="@container space-y-8">
			{rows.map((row) => {
				const blocks = row.map((block) => (
					<Block
						key={block}
						block={block}
						overview={overview}
						slots={slots}
						size={size}
						links={links}
					/>
				));
				return row.length === 1 ? (
					blocks
				) : (
					<div key={row[0]} className={row.length === 2 ? TWO_IN_A_ROW : THREE_IN_A_ROW}>
						{blocks}
					</div>
				);
			})}
		</div>
	);
}

type Size = "lg" | "md";

/** Whether a block has anything to show: its data, or the slot that the page filled. */
function has(block: OverviewBlock, overview: WorkOverviewData, slots: Slots): boolean {
	switch (block) {
		case "period": {
			return true;
		}
		case "attention": {
			return (overview.attention ?? []).length > 0 || overview.since !== undefined;
		}
		case "people":
		case "allPeople":
		case "openWork":
		case "trends": {
			return slots[block] !== undefined;
		}
		case "waitingForReview": {
			return (overview.waitingForReview?.lanes ?? []).length > 0;
		}
		case "openRequests": {
			return (overview.openWork ?? []).length > 0;
		}
		case "practices": {
			return (overview.practices?.rows ?? []).length > 0;
		}
		case "flows": {
			return (overview.flows ?? []).length > 0;
		}
		case "reviewing": {
			return (overview.reviewing ?? []).length > 0;
		}
		case "newcomers": {
			return (overview.newcomers?.rows ?? []).length > 0;
		}
		case "measures": {
			return (overview.measures ?? []).some(({ total }) => total > 0);
		}
		case "releases": {
			return (overview.releases?.milestones ?? []).length > 0;
		}
		case "years": {
			return (overview.years?.tools ?? []).length > 0;
		}
		case "places": {
			return (overview.places ?? []).length > 0;
		}
	}
}

interface BlockProps {
	block: OverviewBlock;
	overview: WorkOverviewData;
	slots: Slots;
	size: Size;
	links: OverviewLinks;
}

/** One block under its heading. It knows its data and its links, and nothing of its place. */
function Block({ block, overview, slots, size, links }: BlockProps): ReactNode {
	const { listLink } = links;
	switch (block) {
		case "period": {
			return (
				<Period label={overview.period.label} coverage={overview.coverage} listLink={listLink} />
			);
		}
		case "attention": {
			return <Attention overview={overview} listLink={listLink} />;
		}
		case "people":
		case "allPeople": {
			return (
				<Section size={size} title={block === "people" ? "Active people" : "People"}>
					{slots[block]}
				</Section>
			);
		}
		case "openWork":
		case "trends": {
			return slots[block];
		}
		case "waitingForReview": {
			return overview.waitingForReview === undefined ? null : (
				<Lanes
					title="Waiting for review"
					lanes={overview.waitingForReview.lanes}
					axis={overview.waitingForReview.axis}
					query={overview.waitingForReview.query}
					size={size}
					{...links}
				/>
			);
		}
		case "openRequests": {
			return <OpenRequests open={overview.openWork ?? []} size={size} links={links} />;
		}
		case "practices": {
			return <Practices overview={overview} size={size} links={links} />;
		}
		case "flows": {
			return (
				<Section size={size} title="Time to merge">
					<OverviewFlows
						flows={overview.flows ?? []}
						previous={overview.period.previous}
						listLink={listLink}
					/>
				</Section>
			);
		}
		case "reviewing":
		case "newcomers":
		case "measures": {
			return <NarrowBlock block={block} overview={overview} size={size} links={links} />;
		}
		case "releases": {
			return overview.releases === undefined ? null : (
				<Releases releases={overview.releases} size={size} listLink={listLink} />
			);
		}
		case "years": {
			return <Years overview={overview} size={size} listLink={listLink} />;
		}
		case "places": {
			return <OverviewPlaces tables={overview.places ?? []} {...links} />;
		}
	}
}

/** The blocks that can share a row: code reviews, new contributors and the counts of each tool. */
function NarrowBlock({ block, overview, size, links }: Omit<BlockProps, "slots">) {
	const { listLink } = links;
	const reviewing = overview.reviewing ?? [];
	if (block === "reviewing") {
		return (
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
		);
	}
	if (block === "newcomers" && overview.newcomers !== undefined) {
		const { rows, total } = overview.newcomers;
		return (
			<Section size={size} title={<Counted title="New contributors" count={rows.length} />}>
				<OverviewNewcomers rows={rows} total={total} {...links} />
			</Section>
		);
	}
	if (block === "measures") {
		return (
			<Section size={size} title="Activity">
				<OverviewMeasures
					measures={overview.measures ?? []}
					period={overview.period.label}
					previous={overview.period.previous}
					listLink={listLink}
				/>
			</Section>
		);
	}
	return null;
}

type Listed = { overview: WorkOverviewData; size: Size } & Pick<OverviewLinks, "listLink">;

/**
 * What waits for the reader, each state under its tool's own words, and beside it what happened
 * since the last visit.
 */
function Attention({ overview, listLink }: Omit<Listed, "size">) {
	const attention = overview.attention ?? [];
	return (
		<div className="flex flex-wrap items-center gap-x-10 gap-y-4">
			{attention.length > 0 && <OverviewAttention attention={attention} listLink={listLink} />}
			{overview.since !== undefined && (
				<div className="min-w-0 flex-1 basis-full @4xl:basis-0">
					<OverviewSinceLine since={overview.since} listLink={listLink} />
				</div>
			)}
		</div>
	);
}

/** The open requests of each tool. Two tools stand side by side on a wide surface. */
function OpenRequests({
	open,
	size,
	links,
}: {
	open: readonly OverviewOpenWork[];
	size: Size;
	links: OverviewLinks;
}) {
	const blocks = open.map((entry) => (
		<Lanes
			key={entry.key}
			title={entry.title}
			lanes={entry.lanes}
			axis={entry.axis}
			query={entry.query}
			size={size}
			{...links}
		/>
	));
	return open.length === 2 ? <div className={TWO_IN_A_ROW}>{blocks}</div> : blocks;
}

function Practices({
	overview,
	size,
	links,
}: {
	overview: WorkOverviewData;
	size: Size;
	links: OverviewLinks;
}) {
	const { practices } = overview;
	if (practices === undefined) {
		return null;
	}
	let count = 0;
	for (const row of practices.rows) {
		count += row.elsewhere;
		for (const open of Object.values(row.open)) {
			count += open;
		}
	}
	return (
		<Section
			size={size}
			title={
				<Counted
					title="Review results"
					count={count}
					unit={count === 1 ? "open problem" : "open problems"}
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
	);
}

/** One calendar for each tool, with the tool's name over it when there are two. */
function Years({ overview, size, listLink }: Listed) {
	const { years } = overview;
	if (years === undefined) {
		return null;
	}
	return (
		<Section size={size} title="Calendar">
			<ul className="grid gap-x-10 gap-y-6 @5xl:grid-cols-2">
				{years.tools.map((year) => (
					<li key={year.key} className="min-w-0 space-y-2">
						{years.tools.length > 1 && <Tool provider={year.provider} />}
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

interface LanesProps extends OverviewLinks {
	/** "Waiting for review", "Open pull requests". */
	title: string;
	lanes: readonly OverviewLane[];
	axis: string;
	/** The filter of the list of all of them, behind "Show all". */
	query?: string;
	size: Size;
}

/** Open requests in lanes by how long they are open. A lane's name opens its list, and "Show all" the list of all lanes. */
function Lanes({ title, lanes, axis, query, size, listLink, itemLink }: LanesProps) {
	const items = new Map(lanes.flatMap((lane) => lane.items.map((item) => [item.key, item])));
	let count = 0;
	for (const lane of lanes) {
		count += lane.count ?? lane.items.length;
	}
	const all = query === undefined || count === 0 ? undefined : listLink?.(query);
	const inSentence = `${title.charAt(0).toLowerCase()}${title.slice(1)}`;
	return (
		<Section
			size={size}
			title={<Counted title={title} count={count} />}
			actions={
				all && (
					<InlineLink tone="muted" render={all}>
						Show all<span className="sr-only">{inSentence}</span>
					</InlineLink>
				)
			}
		>
			{count === 0 ? (
				<p className="text-sm text-muted-foreground">No {inSentence}</p>
			) : (
				<WaitingLanes
					label={title}
					lanes={lanes.map((lane) => ({
						...lane,
						icon:
							lane.icon ??
							(lane.provider === undefined ? undefined : <ToolMark provider={lane.provider} />),
					}))}
					axisLabel={axis}
					laneLink={(lane) => listLink?.(lanes.find(({ key }) => key === lane.key)?.query ?? "")}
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

function ToolMark({ provider }: { provider: string }) {
	const Icon = useWorkGlyph("tool", provider);
	return <Icon aria-hidden className="size-4 shrink-0" />;
}

/** A tool by its name and mark, over what is counted within it. */
function Tool({ provider }: { provider: string }) {
	return (
		<p className="flex items-center gap-1.5 text-sm font-medium">
			<ToolMark provider={provider} />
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
				<div className={TWO_IN_A_ROW}>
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
