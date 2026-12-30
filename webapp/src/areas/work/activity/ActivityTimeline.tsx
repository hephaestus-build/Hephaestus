import { cn } from "cn";
import { ChevronRightIcon } from "lucide-react";
import { type ReactNode, useId } from "react";
import { LinkedWorkAction } from "@/areas/work/items/LinkedWorkAction";
import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";
import { WorkLink } from "@/components/patterns/details/WorkLink";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { ItemContent } from "@/components/ui/item";
import { useActivityGrammar } from "./activity-grammar";
import { personLevel } from "./activity-search";
import { ActivityItemFacts } from "./ActivityItemFacts";
import { timelineRow, type TimelineEvent, type TimelineRow } from "./timeline-events";

import { ItemReference, RefGroup } from "@/integrations/items/ItemReference";
import { refText } from "@/integrations/items/ladder";
import { count } from "@/integrations/items/phrasing";
import { formatDate, formatDateTime, formatDayTime, formatShortDay, formatTime } from "@/lib/dates";
import { isVisibleReference } from "@/lib/item-reference";
import { formatNumber } from "@/lib/numbers";
import { hasText } from "@/lib/text";
import { ActionChips } from "./ActionChip";
import { cellEvents, type TimelineColumn } from "./activity-timeline";
import { WorkRowContent } from "./WorkRowContent";

interface TimelineProps {
	columns: TimelineColumn[];
	today: Date;
	workspaceSlug: string;
	subjectId?: number;
}

export interface ActivityTimelineFrameProps extends TimelineProps {
	title: ReactNode;
	/** Text for the disclosure, independent of any links in the title cell. */
	name: string;
	/** When the item has no linked-work action, the history can still open its details. */
	detailsId?: string;
	lastOccurredAt: Date;
	/** Newest first. A review is separate from the provider's limit. */
	events: readonly TimelineEvent[];
	omitted: number;
	cutoff?: Date;
	totals?: ReactNode;
}

const grid =
	"grid grid-cols-1 items-center ps-8 pe-2 @min-[38rem]/log:grid-cols-[minmax(0,55fr)_minmax(0,45fr)] @min-[54rem]/log:grid-cols-[minmax(0,35fr)_minmax(0,24fr)_minmax(0,41fr)]";
const cells = "col-span-full grid grid-flow-col auto-cols-fr @min-[54rem]/log:col-span-1";

function Axis({ columns, eventHeading }: { columns: TimelineColumn[]; eventHeading: string }) {
	return (
		<div
			aria-hidden
			className={cn(
				grid,
				"sticky top-0 z-10 rounded-t-lg border-b bg-background py-1 text-xs font-medium text-muted-foreground",
			)}
		>
			<span className="hidden @min-[54rem]/log:block">Item</span>

			<span className="hidden justify-between pe-2 @min-[54rem]/log:flex">
				{eventHeading}
				{columns[0]?.unit === "week" && <span>Week of</span>}
			</span>
			<div className={cells}>
				{columns.map(({ first, label, top, bottom }, index) => (
					<span
						key={first.getTime()}
						title={label}
						className="@container/tick flex justify-center text-center tabular-nums"
					>
						<span
							className={cn(
								"flex flex-col items-center",
								(columns.length - index) % 2 === 0 && "@max-[2rem]/tick:hidden",
							)}
						>
							<span>{top}</span>
							<span className="text-foreground">{bottom}</span>
						</span>
					</span>
				))}
			</div>
		</div>
	);
}

function Incomplete() {
	const pattern = useId();
	return (
		<svg
			aria-hidden
			className="pointer-events-none absolute inset-0 size-full text-muted-foreground/30"
		>
			<defs>
				<pattern id={pattern} patternUnits="userSpaceOnUse" width="7" height="7">
					<path d="M0 7 7 0" stroke="currentColor" />
				</pattern>
			</defs>
			<rect width="100%" height="100%" fill={`url(#${pattern})`} />
		</svg>
	);
}

function Marks({
	events,
	primary,
	limit,
}: {
	events: readonly TimelineEvent[];
	primary: TimelineEvent;
	limit: number;
}) {
	const shown =
		events.length <= limit
			? events
			: [primary, ...events.filter((event) => event !== primary).slice(0, limit - 2)];
	const extra = events.length - shown.length;
	return (
		<>
			{[...shown]
				.sort((a, b) => a.at.getTime() - b.at.getTime())
				.map(({ icon: Icon, ink }, index) => (
					<Icon key={index} aria-hidden size={14} className={cn("shrink-0", ink)} />
				))}
			{extra > 0 && (
				<span className="rounded bg-muted text-xs font-medium tabular-nums @max-[1.5rem]/cell:text-2xs">
					+{formatNumber(extra)}
				</span>
			)}
		</>
	);
}

function EventStrip({
	events,
	cutoff,
	columns,
	today,
}: Pick<ActivityTimelineFrameProps, "columns" | "today" | "events" | "cutoff">) {
	return (
		<span aria-hidden className={cn(cells, "self-stretch")}>
			{columns.map((column) => {
				const { inside, primary } = cellEvents(events, column);
				const partial = cutoff !== undefined && column.first <= cutoff;
				const title = [
					column.label,
					...(partial ? ["Incomplete history"] : []),
					...inside.map(({ at, label, actor }) =>
						[formatDayTime(at, today), label, actor && refText(actor.reference, "named")]
							.filter(Boolean)
							.join(" · "),
					),
				].join("\n");
				return (
					<span
						key={column.first.getTime()}
						title={title}
						className="@container/cell relative flex min-h-6 items-center justify-center border-s last:border-e"
					>
						{partial && <Incomplete />}
						{primary && (
							<>
								<span className="relative flex items-center justify-center gap-0.5 @max-[2.4rem]/cell:flex-col @min-[4.5rem]/cell:hidden">
									<Marks primary={primary} events={inside} limit={2} />
								</span>
								<span className="relative hidden items-center justify-center gap-0.5 @min-[4.5rem]/cell:flex">
									<Marks primary={primary} events={inside} limit={4} />
								</span>
							</>
						)}
					</span>
				);
			})}
		</span>
	);
}

function EventText({
	event: { actor, label, reviewId, reviewedPerson, person },
	subjectId,
	workspaceSlug,
}: {
	event: TimelineEvent;
	subjectId?: number;
	workspaceSlug?: string;
}) {
	if (reviewId !== undefined && workspaceSlug !== undefined) {
		return (
			<InlineLink
				tone="prose"
				render={
					<ReviewLink
						workspaceSlug={workspaceSlug}
						reviewId={reviewId}
						view={reviewedPerson ? "workspace" : undefined}
					/>
				}
			>
				{label}
			</InlineLink>
		);
	}
	const link = workspaceSlug !== undefined && person !== undefined;
	const name = actor && (
		<ItemReference
			to={actor.reference}
			quiet
			level="named"
			interactive={workspaceSlug !== undefined && !link}
		/>
	);
	return (
		<span
			className={cn(
				"inline-flex min-w-0 flex-wrap items-center gap-x-1.5 wrap-anywhere",
				subjectId !== undefined && actor?.id === subjectId && "font-semibold",
			)}
		>
			{label}
			{actor && <span>·</span>}
			{link ? (
				<InlineLink
					tone="prose"
					render={
						<DetailStackLink
							entry={personLevel(person.login)}
							levelSearch={{ source: person.source }}
						/>
					}
				>
					{name}
				</InlineLink>
			) : (
				name
			)}
		</span>
	);
}

function Stamp({ at, today }: { at: Date; today: Date }) {
	return (
		<time
			className="text-xs text-muted-foreground tabular-nums"
			title={formatDateTime(at)}
			dateTime={at.toISOString()}
		>
			{at.getFullYear() === today.getFullYear() ? formatShortDay(at) : formatDate(at)},{" "}
			<span className="whitespace-nowrap">{formatTime(at)}</span>
		</time>
	);
}

function PeriodTotals({ item }: { item: TimelineRow["item"] }) {
	const provider = isVisibleReference(item.work?.reference)
		? item.work.reference.origin.provider
		: undefined;
	return (
		<div className="flex min-w-0 flex-col gap-1 text-xs">
			<div className="flex min-w-0 flex-wrap items-center gap-x-2 gap-y-1">
				<span className="font-medium">Period totals</span>
				<ActionChips actions={item.actions} display="work" provider={provider} />
			</div>
			{item.people.length > 0 && (
				<div className="wrap-anywhere text-muted-foreground">
					Credited to{" "}
					<RefGroup items={item.people.map((person) => person.reference)} level="named" limit={2} />
				</div>
			)}
		</div>
	);
}

function History({
	name,
	detailsId,
	events,
	totals,
	cutoff,
	today,
	workspaceSlug,
	subjectId,
}: Pick<
	ActivityTimelineFrameProps,
	"name" | "detailsId" | "today" | "workspaceSlug" | "subjectId" | "events" | "totals" | "cutoff"
>) {
	return (
		<div className="space-y-3 border-t bg-muted/50 px-4 py-3 text-sm">
			{totals}
			{cutoff && <p>Stripes mark dates with incomplete history.</p>}
			<ol className="space-y-2">
				{[...events].reverse().map((event, index) => (
					<li key={index} className="flex items-start gap-1.5">
						<span className="w-20 shrink-0 @min-[28rem]/log:w-32">
							<Stamp at={event.at} today={today} />
						</span>
						<span className="flex min-w-0 flex-1 items-center gap-1.5">
							<event.icon aria-hidden className={cn("shrink-0", event.ink)} size={16} />
							<EventText event={event} subjectId={subjectId} workspaceSlug={workspaceSlug} />
						</span>
					</li>
				))}
			</ol>
			{hasText(detailsId) && (
				<InlineLink
					render={<WorkLink workspaceSlug={workspaceSlug} itemId={detailsId} />}
					tone="action"
					size="sm"
				>
					Item details<span className="sr-only"> for {name}</span>
				</InlineLink>
			)}
		</div>
	);
}

export function ActivityTimelineRow({
	item,
	inPlace = true,
	personSource,
	...props
}: TimelineProps & { item: TimelineRow["item"]; inPlace?: boolean; personSource?: string }) {
	const { work } = item;
	const grammar = useActivityGrammar(
		isVisibleReference(work?.reference) ? work.reference.origin.provider : undefined,
	);
	const { events, omitted, cutoff } = timelineRow(item, grammar, personSource);
	return (
		<ActivityTimelineFrame
			{...props}
			detailsId={
				isVisibleReference(work?.reference) && !item.hasLinkedWork ? item.itemId : undefined
			}
			lastOccurredAt={item.lastOccurredAt}
			name={work ? refText(work.reference, "named") : "unavailable work"}
			events={events}
			omitted={omitted}
			cutoff={cutoff}
			totals={omitted > 0 || events.length === 0 ? <PeriodTotals item={item} /> : undefined}
			title={
				<div className="flex min-w-0 items-start">
					<ItemContent>
						{work && (
							<WorkRowContent
								itemId={item.itemId}
								latestEvent={events[0]?.label}
								inPlace={inPlace}
								work={work}
								captions={[]}
							/>
						)}
						{item.activity && (
							<div className="ps-5 empty:hidden">
								<ActivityItemFacts item={item.activity} />
							</div>
						)}
					</ItemContent>
					<LinkedWorkAction item={item} />
				</div>
			}
		/>
	);
}

/** A row uses the same columns and disclosure for every source, even without a place or author. */
export function ActivityTimelineFrame({
	title,
	name,
	detailsId,
	lastOccurredAt,
	events,
	omitted,
	cutoff,
	totals,
	columns,
	today,
	subjectId,
	workspaceSlug,
}: ActivityTimelineFrameProps) {
	const [latest] = events;
	const shown = events.filter((event) => event.reviewId === undefined).length;
	return (
		<li data-agent-hidden>
			<Collapsible>
				<div
					className={cn(
						grid,
						"relative gap-y-1 py-1.5 text-sm hover:bg-muted/50 has-[[data-open]]:bg-muted/50",
					)}
				>
					<div className="min-w-0 pe-2">
						{title}
						{omitted > 0 && shown > 0 && (
							<span className="block ps-5 text-xs font-medium wrap-anywhere">
								Latest {formatNumber(shown)} of{" "}
								{count(shown + omitted, { one: "event", many: "events" })}
							</span>
						)}
					</div>
					{latest ? (
						<>
							<CollapsibleTrigger className="group min-h-6 w-full self-stretch text-start focus-visible:outline-hidden focus-visible:after:pointer-events-none focus-visible:after:absolute focus-visible:after:inset-0 focus-visible:after:rounded-sm focus-visible:after:ring-3 focus-visible:after:ring-focus-halo focus-visible:after:outline-1 focus-visible:after:-outline-offset-1 focus-visible:after:outline-ring focus-visible:after:ring-inset">
								<span className="flex min-w-0 flex-wrap items-center gap-1">
									<span className="absolute inset-y-0 start-0 grid w-8 place-items-center">
										<ChevronRightIcon
											aria-hidden
											className="size-4 shrink-0 text-muted-foreground group-data-open:rotate-90 rtl:-scale-x-100"
										/>
									</span>
									<span className="sr-only">Events for {name}. Latest event </span>
									<span className="flex min-w-0 flex-wrap items-baseline gap-x-2 @min-[38rem]/log:flex-col @min-[38rem]/log:pe-2">
										<span className="flex min-w-0 flex-wrap items-center gap-1">
											{latest.reviewId !== undefined && <HephaestusMark label="Hephaestus" />}
											<EventText event={latest} subjectId={subjectId} />
										</span>
										<Stamp at={latest.at} today={today} />
									</span>
								</span>
							</CollapsibleTrigger>
							<EventStrip events={events} cutoff={cutoff} columns={columns} today={today} />
						</>
					) : (
						<>
							<div data-aggregate className="flex min-w-0 flex-col gap-1 pe-2">
								{totals}
								<span className="text-xs text-muted-foreground">
									Last activity ·{" "}
									<time
										title={formatDateTime(lastOccurredAt)}
										dateTime={lastOccurredAt.toISOString()}
									>
										{formatDayTime(lastOccurredAt, today)}
									</time>
								</span>
							</div>
							<div aria-hidden className={cells}>
								{columns.map(({ first, after, label }) => (
									<span
										key={first.getTime()}
										title={label}
										className="flex min-h-6 items-center justify-center border-s last:border-e"
									>
										{lastOccurredAt >= first && lastOccurredAt < after && (
											<span className="size-2 rounded-full bg-muted-foreground" />
										)}
									</span>
								))}
							</div>
						</>
					)}
				</div>
				<CollapsibleContent>
					<History
						name={name}
						detailsId={detailsId}
						events={events}
						totals={totals}
						cutoff={cutoff}
						today={today}
						subjectId={subjectId}
						workspaceSlug={workspaceSlug}
					/>
				</CollapsibleContent>
			</Collapsible>
		</li>
	);
}

/** Keep the same axis above every place, including the ones below the fold. */
export function ActivityTimeline({
	columns,
	eventHeading = "Latest event",
	children,
}: {
	columns: TimelineColumn[];
	eventHeading?: string;
	children: ReactNode;
}) {
	return (
		<div className="group/log @container/log min-w-0 rounded-lg border bg-card">
			<p className="hidden text-xs text-muted-foreground group-has-[[data-aggregate]]/log:block">
				Each dot marks the last activity on an item. Blank dates may have earlier activity.
			</p>
			<Axis columns={columns} eventHeading={eventHeading} />
			{children}
		</div>
	);
}
