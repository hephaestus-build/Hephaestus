import { Link, useRouter } from "@tanstack/react-router";
import { cn } from "cn";
import { startOfDay, startOfWeek, subDays, formatDistance } from "date-fns";
import { millisecondsInWeek } from "date-fns/constants";
import { HistoryIcon, XIcon } from "lucide-react";
import { type ReactElement, createContext, use, useState } from "react";
import { BarChart, Bar, XAxis, YAxis } from "recharts";
import type { ProviderReference, VisibleReference } from "@/api/types.gen";
import { WorkItemDetails, type WorkItemState } from "@/areas/work/items/WorkItemDetails";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import {
	DetailBoundary,
	type DetailView,
	useDetailLink,
	useDismissDetail,
	useSelectedDetailPath,
} from "@/components/patterns/details/DetailBoundary";
import { BAR_RADIUS, MAX_BAR_SIZE, TRACK_FILL } from "@/components/patterns/metrics/bar-chart";
import { PersonAvatar } from "@/components/ui/avatar";
import { Button } from "@/components/ui/button";
import { ChartContainer } from "@/components/ui/chart";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { CopyButton } from "@/components/ui/copy-button";
import { InlineLink } from "@/components/ui/inline-link";
import { SearchInput } from "@/components/ui/input-group";
import {
	Popover,
	PopoverTrigger,
	PopoverTitle,
	PopoverContent,
	PopoverClose,
} from "@/components/ui/popover";
import {
	Table,
	TableHead,
	TableHeader,
	TableRow,
	TableBody,
	TableCell,
} from "@/components/ui/table";
import { Tabs, TabsContent } from "@/components/ui/tabs";
import { Toggle } from "@/components/ui/toggle";
import { Tooltip, TooltipTrigger, TooltipContent } from "@/components/ui/tooltip";

import { useNow } from "@/hooks/use-now";
import type { ActivityMeasure, LibraryAdapter } from "@/integrations/define-integration";
import { ItemReference, ItemScope } from "@/integrations/items/ItemReference";
import { describeRef, emptyScope, placeName, refKey, refText } from "@/integrations/items/ladder";
import { usePresentation } from "@/integrations/items/presentation";
import { Where, type WhereProps } from "@/integrations/places/Where";
import { useArtwork, useWorkGlyph } from "@/integrations/registry";
import { settingsLink } from "@/lib/commands/settings-pages";
import { formatDate, formatUtcShortDay } from "@/lib/dates";

import { address } from "@/lib/external-address";
import { isAvailableReference } from "@/lib/item-reference";

import { formatNumber } from "@/lib/numbers";

import { useActivityGrammar } from "./activity-grammar";
import { ACTIVITY_KINDS } from "./activity-kind-defs";
import { ambiguousKeys } from "./activity-options";
import type { ActivityPeriod } from "./activity-period";
import { ACTIVITY_RANGE_DEFS } from "./activity-range";
import type { WorkspaceActivityView } from "./activity-search";
import { weekStarts } from "./activity-tally";
import { ActivityPeriodPicker } from "./ActivityPeriodPicker";
import { ActivityTabs } from "./ActivityViews";

import { activityEvent } from "./timeline-events";

interface WorkEvent {
	reference: VisibleReference;
	occurredAt: Date;
	provider: string;
	kind: string;
}
interface CountedWork {
	reference: ProviderReference;
	review?: { event: WorkEvent; author?: { name: string; avatarUrl?: string } };
}
interface ReviewRequest {
	reviewer?: string;
	since?: Date;
}
interface Person {
	key: string;
	name: string;
	own: boolean;
	linkAccount?: string;
	accounts: VisibleReference[];
	lastWork?: WorkEvent;
	current: { reference: VisibleReference; request?: ReviewRequest }[];
	cells: { provider: string; kind: string; items: CountedWork[] }[];
	events: WorkEvent[];
}
export interface WorkspacePeople {
	period: ActivityPeriod;
	from: Date;
	to: Date;
	latest: (WorkEvent & { name: string })[];
	tools: LibraryAdapter[];
	showPlaces: boolean;
	since?: Date;
	connected: VisibleReference[][];
	people: Person[];
	automation: Person[];
	items: WorkEntry[];
	timings: TrendSeries[];
	weeks: { start: Date; provider: string; kind: string; items: VisibleReference[] }[];
}

const Tools = createContext<readonly LibraryAdapter[]>([]);
const ShowPlaces = createContext(false);
const OpenItem = createContext<((item: VisibleReference) => void) | undefined>(undefined);
function NamedWork({ item, compact = false }: { item: VisibleReference; compact?: boolean }) {
	const tool = use(Tools).find((candidate) => candidate.provider === item.origin.provider);
	const { icon, ink, label: state } = usePresentation(item);
	const Glyph = tool?.activityMeasures?.find((measure) => measure.kind === item.kind)?.icon ?? icon;
	const { label, suffix, note } = describeRef(item, "named", emptyScope);
	return (
		<span className="flex items-start gap-1 leading-5 whitespace-normal">
			<span className="flex h-5 w-4 shrink-0 items-center justify-center" title={state}>
				<Glyph aria-hidden size={16} className={ink} />
			</span>
			<span className={compact ? "truncate" : undefined}>
				{label}
				{suffix !== undefined && (
					<span className="font-normal text-muted-foreground">&nbsp;{suffix}</span>
				)}
				{note && <span className="font-normal text-muted-foreground"> · {note}</span>}
			</span>
		</span>
	);
}
function WorkTitle({
	item,
	includePlace = true,
	compact = false,
}: {
	item: ProviderReference;
	includePlace?: boolean;
	compact?: boolean;
}) {
	const open = use(OpenItem);
	const showPlace = use(ShowPlaces);
	if (!open || !isAvailableReference(item)) {
		return <ItemReference to={item} level="named" />;
	}
	return (
		<InlineLink
			onClick={() => open(item)}
			className="max-w-full min-w-0"
			title={compact ? refText(item, "named") : undefined}
		>
			<NamedWork item={item} compact={compact} />
			{includePlace && showPlace && placeName(item) !== undefined && (
				<span className="block ps-5 text-xs font-normal text-muted-foreground">
					{placeName(item)}
				</span>
			)}
		</InlineLink>
	);
}
function Identity({
	row,
	repeated,
	selected,
	onSelect,
}: {
	row: Person;
	repeated: boolean;
	selected: boolean;
	onSelect: () => void;
}) {
	const { accounts, name } = row;
	const tools = use(Tools);
	const Mark =
		accounts.length === 1
			? tools.find((tool) => tool.provider === accounts[0]?.origin.provider)?.mark
			: undefined;
	const handles = accounts.map((account) => account.nativeLabel).join(" · ");
	return (
		<div className="flex items-center gap-2">
			<span className="relative shrink-0">
				<PersonAvatar person={{ name, avatarUrl: accounts[0]?.avatarUrl }} />
				{Mark && (
					<span className="absolute -end-1 -bottom-1 rounded-full bg-card p-px">
						<Mark size={12} aria-label={accounts[0]?.origin.name} />
					</span>
				)}
			</span>
			<div className="min-w-0">
				<div className="flex items-center gap-1">
					<InlineLink onClick={onSelect} lines={1} title={name}>
						{name}
					</InlineLink>
					{selected && <span className="sr-only">Selected person</span>}
					{row.own && <span className="text-xs text-muted-foreground">You</span>}
				</div>
				<div className="flex items-center gap-1 text-xs text-muted-foreground">
					{(repeated || accounts.length > 1) && (
						<span className="truncate" title={handles}>
							{handles}
						</span>
					)}
					{row.own && row.linkAccount !== undefined && (
						<InlineLink
							size="xs"
							tone="muted"
							lines={1}
							title={`Link your ${row.linkAccount} account`}
							render={<Link {...settingsLink("account", "connected-accounts")} />}
						>
							Link {row.linkAccount}
						</InlineLink>
					)}
				</div>
			</div>
		</div>
	);
}

function PersonWork({ person, starts }: { person: Person; starts: Date[] }) {
	const places = new Set(
		person.cells.flatMap((cell) =>
			cell.items.flatMap(({ reference: item }) => {
				const name = isAvailableReference(item) && placeName(item);
				return typeof name === "string" ? [name] : [];
			}),
		),
	);
	return (
		<div data-agent-hidden className="space-y-5 text-sm">
			<div className="flex items-center gap-2 text-muted-foreground">
				<PersonAvatar
					size="sm"
					person={{ name: person.name, avatarUrl: person.accounts[0]?.avatarUrl }}
				/>
				<span>
					{person.accounts
						.map((account) => [account.origin.name, account.nativeLabel].join(" "))
						.join(" · ")}
				</span>
			</div>
			<section className="space-y-2">
				<h3 className="font-medium">Now</h3>
				{person.current.length === 0 && <p className="text-muted-foreground">No open work.</p>}
				{person.current.map((item) => (
					<CurrentItem item={item} key={refKey(item.reference)} />
				))}
			</section>
			<section className="space-y-2">
				<h3 className="font-medium">Last action</h3>
				{person.lastWork ? (
					<LastWork event={person.lastWork} />
				) : (
					<p className="text-muted-foreground">No activity in this range.</p>
				)}
			</section>
			{person.events.length > 0 && (
				<section className="border-t pt-4">
					<h3 className="mb-2 font-medium">Activity by week</h3>
					<Weeks row={person} starts={starts} />
				</section>
			)}
			{places.size > 0 && (
				<section className="space-y-2 border-t pt-4">
					<h3 className="font-medium">Places</h3>
					<ul>
						{[...places].map((place) => (
							<li key={place}>{place}</li>
						))}
					</ul>
				</section>
			)}
		</div>
	);
}

function EventMark({
	event,
	showLabel = false,
	textOnly = false,
}: {
	event: WorkEvent;
	showLabel?: boolean;
	textOnly?: boolean;
}) {
	const grammar = useActivityGrammar(event.provider);
	const code = ACTIVITY_KINDS.find((candidate) => candidate === event.kind);
	const action = code
		? activityEvent(code, event.occurredAt, undefined, grammar)
		: grammar.artwork?.activity?.(event.kind);
	const tool = use(Tools).find((candidate) => candidate.provider === event.provider);
	const Icon = action?.icon ?? tool?.mark ?? HistoryIcon;
	const verb =
		action?.label ??
		tool?.activityMeasures?.find((m) => m.kind === event.reference.kind)?.eventLabels?.[
			event.kind
		] ??
		"Activity";
	if (textOnly) {
		return verb;
	}
	const label = [formatDate(event.occurredAt), tool?.name, verb].filter(Boolean).join(" · ");
	return (
		<span className="inline-flex items-center gap-1.5" title={label} role="img" aria-label={label}>
			<Icon aria-hidden className={action && "ink" in action ? action.ink : undefined} size={15} />
			{showLabel && verb}
		</span>
	);
}

function CountIcon({ measure, tool }: { measure: ActivityMeasure; tool: LibraryAdapter }) {
	const artwork = useArtwork(tool.provider);
	const signal =
		measure.state === undefined ? undefined : artwork?.state?.(measure.kind, measure.state);
	const Icon = useWorkGlyph(measure.kind, tool.provider, measure.state);
	const Glyph = measure.icon ?? Icon;
	return <Glyph aria-hidden size={15} className={signal?.ink} />;
}

function WorkCount({
	trigger,
	items,
	title,
	measure,
	tool,
}: {
	trigger?: ReactElement;
	items: CountedWork[];
	title: string;
	measure: ActivityMeasure;
	tool: LibraryAdapter;
}) {
	const amount = formatNumber(items.length);
	const links = items.flatMap(({ reference }) =>
		isAvailableReference(reference) && reference.url !== undefined ? [reference.url] : [],
	);
	const reviews = items.flatMap(({ review }) => (review ? [review] : []));
	const openItem = use(OpenItem);
	const [open, setOpen] = useState(false);
	return (
		<Popover presentation="auto" open={open} onOpenChange={setOpen}>
			{trigger ? (
				<PopoverTrigger render={trigger} />
			) : (
				<PopoverTrigger
					render={<Button variant="ghost" size="xs" />}
					aria-label={`${title}, ${amount}`}
					title={measure.label}
				>
					{reviews.length > 0 ? (
						<span className="flex items-center gap-1">
							{reviews.slice(0, 3).map(({ event, author }) => (
								<span className="relative me-1" key={refKey(event.reference)} title={author?.name}>
									{author && <PersonAvatar size="sm" person={author} />}
									<span
										className={cn(
											"flex",
											author && "absolute -end-1.5 -bottom-1 rounded-full bg-card p-px",
										)}
									>
										<EventMark event={event} />
									</span>
								</span>
							))}
						</span>
					) : (
						<CountIcon measure={measure} tool={tool} />
					)}
					{amount}
				</PopoverTrigger>
			)}
			<PopoverContent data-agent-hidden className="w-96">
				<div className="flex items-center gap-2">
					<PopoverTitle className="flex-1">{title}</PopoverTitle>
					{links.length > 0 && <CopyButton aria-label="Copy links" value={links.join("\n")} />}
					<PopoverClose render={<Button variant="ghost" size="icon-sm" aria-label="Close" />}>
						<XIcon aria-hidden />
					</PopoverClose>
				</div>
				<OpenItem
					value={(item) => {
						setOpen(false);
						openItem?.(item);
					}}
				>
					<ItemScope items={items.map((item) => item.reference)}>
						<ul className="max-h-[50dvh] divide-y overflow-y-auto">
							{items.map(({ reference: item, review }, index) => (
								<li className="py-2" key={index}>
									<WorkTitle item={item} />
									{review && (
										<div className="mt-1 flex items-center gap-1.5 ps-5 text-xs text-muted-foreground">
											{review.author && (
												<>
													<PersonAvatar size="sm" person={review.author} />
													<span className="min-w-0 truncate">{review.author.name}</span> ·{" "}
												</>
											)}
											<EventMark event={review.event} showLabel />
										</div>
									)}
								</li>
							))}
						</ul>
					</ItemScope>
				</OpenItem>
			</PopoverContent>
		</Popover>
	);
}

function waitingLabel(request: ReviewRequest) {
	return request.reviewer === undefined
		? "Waiting for review"
		: `Waiting for ${request.reviewer} to review`;
}
function CurrentItem({ item }: { item: Person["current"][number] }) {
	const now = useNow();
	const { request } = item;
	return (
		<div>
			<WorkTitle item={item.reference} />
			{request && (
				<div className="ps-5 text-xs text-muted-foreground">
					{waitingLabel(request)}
					{request.since && (
						<time dateTime={request.since.toISOString()} title={formatDate(request.since)}>
							{" "}
							· {formatDistance(request.since, now)}
						</time>
					)}
				</div>
			)}
		</div>
	);
}
function CurrentWork({ items, onMore }: { items: Person["current"]; onMore: () => void }) {
	const first = items[0];
	if (!first) {
		return null;
	}
	return (
		<div className="min-w-0 whitespace-normal">
			<WorkTitle item={first.reference} includePlace={false} compact />
			<div className="flex items-center gap-x-2 ps-5 text-xs text-muted-foreground">
				<span className="truncate" title={first.request && waitingLabel(first.request)}>
					{first.request ? waitingLabel(first.request) : placeName(first.reference)}
				</span>
				{items.length > 1 && (
					<InlineLink
						size="xs"
						className="shrink-0"
						onClick={onMore}
						aria-label={`+${formatNumber(items.length - 1)} more open items`}
					>
						+{formatNumber(items.length - 1)}
					</InlineLink>
				)}
			</div>
		</div>
	);
}

function Weeks({ row, starts }: { row: Person; starts: Date[] }) {
	return (
		<div className="space-y-3">
			{[...starts].reverse().map((start) => {
				const events = row.events.filter(
					(event) =>
						event.occurredAt >= start &&
						event.occurredAt.getTime() < start.getTime() + millisecondsInWeek,
				);
				const byItem = new Map<string, { reference: VisibleReference; actions: WorkEvent[] }>();
				for (const event of events) {
					const key = refKey(event.reference);
					const group = byItem.get(key);
					if (group) {
						group.actions.push(event);
					} else {
						byItem.set(key, { reference: event.reference, actions: [event] });
					}
				}
				return (
					events.length > 0 && (
						<div key={start.getTime()}>
							<h4 className="mb-1 text-xs text-muted-foreground">
								Week of {formatUtcShortDay(start)}
							</h4>
							<ul>
								{[...byItem].map(([key, { reference, actions }]) => (
									<li key={key} className="flex items-center gap-2 py-1">
										<WorkTitle item={reference} includePlace={false} compact />
										<span className="ms-auto flex max-w-[54%] shrink-0 items-center gap-1 overflow-x-auto text-xs whitespace-nowrap text-muted-foreground">
											{actions.map((event, index) => (
												<EventMark key={index} event={event} showLabel={index === 0} />
											))}
										</span>
									</li>
								))}
							</ul>
						</div>
					)
				);
			})}
		</div>
	);
}

function workColumns(tools: LibraryAdapter[]) {
	return tools.map((tool) => ({ tool, measures: tool.activityMeasures ?? [] }));
}

function LastWork({ event, compact = false }: { event: WorkEvent; compact?: boolean }) {
	const place = use(ShowPlaces) ? placeName(event.reference) : undefined;
	return (
		<div className="min-w-0 whitespace-normal">
			<WorkTitle item={event.reference} includePlace={false} compact={compact} />
			<div className={cn("ps-5 text-xs text-muted-foreground", compact && "truncate")}>
				<EventMark event={event} textOnly /> · <RelativeTime value={event.occurredAt} />
				{place !== undefined && <> · {place}</>}
			</div>
		</div>
	);
}
function PeopleGrid({
	period,
	rows,
	label,
	columns,
	repeated,
	waiting,
	personPath,
	onPerson,
}: {
	period: ActivityPeriod;
	rows: Person[];
	label: string;
	columns: ReturnType<typeof workColumns>;
	repeated: Set<string>;
	waiting: boolean;
	personPath: (row: Person) => string;
	onPerson: (row: Person) => void;
}) {
	const multi = use(Tools).length > 1;
	const selectedPath = useSelectedDetailPath();
	const open = selectedPath !== undefined;

	return (
		<Table
			bordered
			aria-label={label}
			containerClassName={open ? undefined : "@container/people"}
			className="table-fixed @max-2xl/people:block"
		>
			<TableHeader className="@max-2xl/people:sr-only">
				<TableRow variant="static">
					<TableHead className="w-40 @5xl/people:w-52">
						{label === "Automation" ? "Account" : "Person"}
					</TableHead>
					<TableHead>Now</TableHead>
					<TableHead className={open ? "w-[40%]" : "@2xl/people:w-[30%]"}>Last</TableHead>

					{!open && <TableHead className="@2xl/people:w-56 @5xl/people:w-72">Activity</TableHead>}
				</TableRow>
			</TableHeader>
			<TableBody className="@max-2xl/people:block">
				{rows.map((row) => {
					const { lastWork } = row;
					const selected = selectedPath === personPath(row);
					const current = waiting ? row.current.filter((item) => item.request) : row.current;
					const counts = columns.map(({ tool, measures }) => {
						const cells = measures.flatMap((measure) => {
							const cell = row.cells.find(
								(candidate) =>
									candidate.provider === tool.provider && candidate.kind === measure.kind,
							);
							return cell && cell.items.length > 0 ? [{ cell, measure }] : [];
						});
						const content = cells.length > 0 && (
							<span key={tool.provider} className="inline-flex items-center">
								<span className="me-1">{multi && <tool.mark aria-hidden size={14} />}</span>
								{cells.map(({ cell, measure }) => (
									<WorkCount
										key={cell.kind}
										tool={tool}
										measure={measure}
										items={cell.items}
										title={`${row.name} · ${tool.name} · ${measure.label}`}
									/>
								))}
							</span>
						);
						return content;
					});
					return (
						<TableRow
							className="@max-2xl/people:flex @max-2xl/people:flex-wrap @max-2xl/people:items-center"
							key={row.key}
							variant={(open ? selected : row.own) ? "highlighted" : "default"}
						>
							<TableCell className="py-1 @max-2xl/people:block @max-2xl/people:w-full @max-2xl/people:pt-3">
								<Identity
									row={row}
									selected={selected}
									repeated={repeated.has(row.name)}
									onSelect={() => onPerson(row)}
								/>
							</TableCell>
							<TableCell
								data-empty={current.length === 0 ? "" : undefined}
								className="py-2 @max-2xl/people:block @max-2xl/people:w-full @max-2xl/people:data-empty:hidden"
							>
								<CurrentWork items={current} onMore={() => onPerson(row)} />
							</TableCell>
							<TableCell className="py-1 @max-2xl/people:block @max-2xl/people:w-full">
								{lastWork && <LastWork event={lastWork} compact />}
								{!lastWork && row.events.length === 0 && row.cells.length === 0 && (
									<span className="text-xs whitespace-normal text-muted-foreground">
										{period.kind === "preset" && period.preset !== "all"
											? `No activity in ${ACTIVITY_RANGE_DEFS[period.preset].inSentence}`
											: "No activity in this period"}
									</span>
								)}
							</TableCell>
							{!open && (
								<TableCell className="py-1 @max-2xl/people:block">
									<div className="flex flex-wrap items-center gap-x-2">{counts}</div>
								</TableCell>
							)}
						</TableRow>
					);
				})}
			</TableBody>
		</Table>
	);
}

interface Participant {
	key: string;
	name: string;
	avatarUrl?: string;
	actions: WorkEvent[];
}
interface WorkEntry {
	latest: WorkEvent & { name?: string };
	participants: Participant[];
	excerpt?: string;
	request?: ReviewRequest;
	related: {
		label: string;
		reference: VisibleReference;
		participants: Participant[];
		url?: string;
		excerpt?: string;
	}[];
}
function Participants({ people }: { people: Participant[] }) {
	return (
		<div className="-ms-2 flex flex-wrap gap-x-2 gap-y-1">
			{people.map((person) => (
				<Tooltip key={person.key} toggleable delay={150}>
					<TooltipTrigger render={<Button variant="ghost" size="xs" />}>
						<PersonAvatar size="sm" className="size-5" person={person} />
						{person.name}
					</TooltipTrigger>
					<TooltipContent>
						<span className="block font-medium">{person.name}</span>
						{person.actions.map((action, i) => (
							<span key={i} className="block">
								<EventMark event={action} textOnly /> · <RelativeTime value={action.occurredAt} />
							</span>
						))}
					</TooltipContent>
				</Tooltip>
			))}
		</div>
	);
}
const itemGrid =
	"grid items-start gap-x-5 gap-y-1 @3xl/items:grid-cols-[minmax(0,1.1fr)_minmax(0,1fr)_minmax(0,1fr)]";
const pageSize = 15;
function ItemList({ items, since }: { items: WorkEntry[]; since?: Date }) {
	const [limit, setLimit] = useState(pageSize);
	return (
		<>
			<ItemRows items={items.slice(0, limit)} since={since} />
			{items.length > limit && (
				<Button variant="outline" className="w-full" onClick={() => setLimit(limit + pageSize)}>
					Show more
				</Button>
			)}
		</>
	);
}
function ItemRows({ items, since }: { items: WorkEntry[]; since?: Date }) {
	const now = useNow();
	const today = startOfDay(now);
	const yesterday = subDays(today, 1);
	const week = startOfWeek(now, { weekStartsOn: 1 });
	let previous = "";
	return (
		<ol className="@container/items divide-y border-b" aria-label="Work items">
			{items.map(({ latest, participants, related, request, excerpt }) => {
				const at = latest.occurredAt;
				let day = "Earlier";
				if (at >= today) {
					day = "Today";
				} else if (at >= yesterday) {
					day = "Yesterday";
				} else if (at >= week) {
					day = "This week";
				}
				const heading = previous !== day;
				previous = day;
				const fresh = since !== undefined && at > since;
				return (
					<li key={refKey(latest.reference)} className="text-sm">
						{heading && (
							<h3 className="border-b bg-muted/50 px-2 py-1.5 text-xs font-medium">{day}</h3>
						)}
						<div
							className={cn(
								"space-y-2 border-s-2 px-2 py-3",
								fresh ? "border-highlight" : "border-transparent",
							)}
						>
							<div className={itemGrid}>
								<div>
									<CurrentItem item={{ reference: latest.reference, request }} />
								</div>
								<div className="line-clamp-2 text-muted-foreground">{excerpt}</div>
								<div>
									<Participants people={participants} />
									<div className="mt-1 flex flex-wrap items-center gap-x-1 text-xs text-muted-foreground">
										{fresh && <span className="me-1 font-medium text-highlight">New</span>}
										{participants.length > 1 && latest.name}
										<EventMark event={latest} showLabel /> · <RelativeTime value={at} />
									</div>
								</div>
							</div>
							{related.length > 0 && (
								<ul className="space-y-2">
									{related.map((link) => (
										<li
											key={refKey(link.reference)}
											className={cn(
												itemGrid,
												"@max-3xl/items:ms-2 @max-3xl/items:border-s @max-3xl/items:ps-3",
											)}
										>
											<div className="@3xl/items:ms-2 @3xl/items:border-s @3xl/items:ps-3">
												<WorkTitle item={link.reference} />
											</div>
											<div className="text-xs text-muted-foreground">
												{link.url === undefined ? (
													link.label
												) : (
													<InlineLink
														tone="prose"
														size="xs"
														render={<a href={address(link.url)?.href} />}
													>
														{link.label}
													</InlineLink>
												)}
												{link.excerpt !== undefined && (
													<span className="mt-0.5 line-clamp-2">{link.excerpt}</span>
												)}
											</div>
											<Participants people={link.participants} />
										</li>
									))}
								</ul>
							)}
						</div>
					</li>
				);
			})}
		</ol>
	);
}
interface TrendPoint {
	incomplete?: boolean;
	value: number | null;
	items: VisibleReference[];
}
interface TrendSeries {
	tool: LibraryAdapter;
	measure: ActivityMeasure;
	points: TrendPoint[];
}
const trendGrid =
	"grid grid-cols-[1fr_auto_auto] items-center gap-x-4 gap-y-1 @3xl/trends:grid-cols-[12rem_minmax(0,1fr)_7rem_6rem]";
function trendValue(value: number | null, hours: boolean) {
	if (value === null) {
		return "—";
	}
	const number = formatNumber(Math.round(value * 10) / 10);
	return hours ? `${number} h` : number;
}

function TrendRow({
	starts,
	series,
	currentWeek,
	hours,
	active,
	select,
}: {
	series: TrendSeries;
	currentWeek: boolean;
	starts: Date[];
	hours: boolean;
	active?: number;
	select: (index: number | undefined) => void;
}) {
	const { tool, measure, points } = series;
	const name = tool.openIn?.(measure.kind) ?? tool.name;
	const title = `${name} · ${measure.label}`;
	const values = points.flatMap(({ value, incomplete }, i) =>
		value === null || incomplete === true || (currentWeek && i === points.length - 1)
			? []
			: [value],
	);
	const average =
		values.length === 0 ? null : values.reduce((sum, n) => sum + n, 0) / values.length;
	const max = Math.max(1, ...points.map((point) => point.value ?? 0));
	const scale = `Scale 0–${trendValue(max, hours)}`;
	const color = hours ? "var(--color-chart-2)" : "var(--color-chart-1)";
	return (
		<div
			className={cn(trendGrid, "group/scale relative border-b py-2 text-sm tabular-nums")}
			role="group"
			aria-label={title}
		>
			<div className="flex items-center gap-2">
				<tool.mark size={16} aria-label={name} />
				<div className="@max-3xl/trends:relative @max-3xl/trends:pb-4">
					{measure.label}
					<span className="absolute start-0 bottom-0 hidden text-xs whitespace-nowrap text-muted-foreground group-focus-within/scale:block group-hover/scale:block">
						{scale}
					</span>
				</div>
			</div>
			<div
				className="relative col-span-3 row-start-2 h-12 min-w-0 @3xl/trends:col-span-1 @3xl/trends:col-start-2 @3xl/trends:row-start-1"
				onPointerLeave={() => select(undefined)}
			>
				<ChartContainer
					aria-hidden
					config={{ value: { label: title, color } }}
					className="pointer-events-none aspect-auto h-full w-full"
				>
					<BarChart
						title={title}
						data={points}
						margin={{ top: 4, right: 0, bottom: 0, left: 0 }}
						accessibilityLayer={false}
					>
						<XAxis hide />
						<YAxis hide domain={[0, max]} />
						<Bar
							dataKey="value"
							fill="var(--series-value)"
							radius={BAR_RADIUS}
							maxBarSize={MAX_BAR_SIZE}
							background={{ fill: TRACK_FILL }}
							isAnimationActive={false}
						/>
					</BarChart>
				</ChartContainer>
				<div className="absolute inset-0 grid auto-cols-fr grid-flow-col">
					{starts.map((start, i) => {
						const point = points[i];
						const label = `${title} · Week of ${formatUtcShortDay(start)}`;
						const value = trendValue(point?.value ?? null, hours);
						const count = point?.items.length ?? 0;
						const sample = `${formatNumber(count)} ${count === 1 ? "item" : "items"}`;
						const timing = point?.value === null ? "No events" : `${value}, ${sample}`;
						const description = point?.incomplete === true ? "Partial data" : timing;
						const button = (
							<Button
								variant="ghost"
								size="sm"
								className={cn("h-full w-full min-w-0", active === i && "bg-muted/50")}
								onPointerEnter={() => select(i)}
								onFocus={() => select(i)}
								onBlur={() => select(undefined)}
								aria-label={`${label}, ${hours ? description : value}, ${scale}`}
								aria-disabled={!point || point.items.length === 0}
							>
								{point?.incomplete === true ? (
									<span className="text-xs text-muted-foreground">Partial</span>
								) : (
									active === i && (
										<span className="rounded bg-background px-1 text-xs font-medium text-foreground">
											{value}
										</span>
									)
								)}
							</Button>
						);
						return point && point.items.length > 0 ? (
							<WorkCount
								key={start.getTime()}
								title={hours ? `${label} · ${sample}` : label}
								items={point.items.map((reference) => ({ reference }))}
								measure={measure}
								tool={tool}
								trigger={button}
							/>
						) : (
							<span key={start.getTime()} className="min-w-0">
								{button}
							</span>
						);
					})}
				</div>
			</div>
			<div className="text-end font-medium">
				<span className="block text-xs font-normal text-muted-foreground @3xl/trends:hidden">
					{currentWeek ? "Week so far" : "Last week"}
				</span>
				{trendValue(points.at(-1)?.value ?? null, hours)}
			</div>
			<div className="text-end text-muted-foreground">
				<span className="block text-xs @3xl/trends:hidden">Weekly avg.</span>
				{trendValue(average, hours)}
			</div>
		</div>
	);
}
function ToolTrends({ data, starts }: { data: WorkspacePeople; starts: Date[] }) {
	const [active, select] = useState<number>();
	const now = useNow();
	const last = starts.at(-1);
	const currentWeek =
		last !== undefined && last.getTime() <= now && now < last.getTime() + millisecondsInWeek;
	const series = data.tools.flatMap((tool) =>
		(tool.activityMeasures ?? []).map((measure) => ({
			tool,
			measure,
			points: starts.map((start) => {
				const items =
					data.weeks.find(
						(week) =>
							week.start.getTime() === start.getTime() &&
							week.kind === measure.kind &&
							week.provider === tool.provider,
					)?.items ?? [];
				return { value: items.length, items };
			}),
		})),
	);
	return (
		<section className="@container/trends" aria-label="Weekly activity">
			<div
				className={cn(
					trendGrid,
					"sticky top-0 z-10 border-b bg-background py-2 text-xs text-muted-foreground",
				)}
			>
				<span className="col-span-3 @3xl/trends:col-span-1">Week of</span>
				<div className="col-span-3 flex @3xl/trends:col-span-1">
					{starts.map((start, i) => (
						<span
							key={start.getTime()}
							onPointerEnter={() => select(i)}
							onPointerLeave={() => select(undefined)}
							className={cn(
								"min-w-0 flex-1 text-center",
								active === i && "font-semibold text-foreground",
							)}
						>
							{formatUtcShortDay(start)}
						</span>
					))}
				</div>
				<span className="hidden text-end @3xl/trends:block">
					{currentWeek ? "This week so far" : "Last week"}
				</span>
				<span className="hidden text-end @3xl/trends:block">Weekly avg.</span>
			</div>
			{series.map((row) => (
				<TrendRow
					currentWeek={currentWeek}
					key={row.tool.provider + row.measure.kind}
					series={row}
					starts={starts}
					active={active}
					select={select}
					hours={false}
				/>
			))}
			{data.timings.length > 0 && (
				<>
					<h3 className="mt-5 text-sm font-medium">Time to review and merge</h3>
					<p className="mb-2 text-xs text-muted-foreground">
						Median hours from when the change opened to its first review or merge, by week of the
						event. The weekly average skips the current week and weeks with partial data or no
						events.
					</p>
					{data.timings.map((row) => (
						<TrendRow
							currentWeek={currentWeek}
							key={row.tool.provider + row.measure.kind}
							series={row}
							starts={starts}
							active={active}
							select={select}
							hours
						/>
					))}
				</>
			)}
		</section>
	);
}
type ReadyItem = Omit<Extract<WorkItemState, { status: "ready" }>, "links">;
interface PanelProps {
	data: WorkspacePeople;
	where: WhereProps;
	workspaceSlug: string;
	itemPath: (item: VisibleReference) => string;
	itemAt: (path: string) => ReadyItem | undefined;
	view?: WorkspaceActivityView;
	onViewChange?: (view: WorkspaceActivityView) => void;
	onPeriodChange: (period: ActivityPeriod) => void;
}
export function WorkspacePeopleTable(props: PanelProps) {
	return <WorkPanels key={props.where.value} {...props} />;
}

function useOpenItem(itemPath: PanelProps["itemPath"], replace = false) {
	const router = useRouter();
	const detailLink = useDetailLink();
	return (item: VisibleReference) => {
		void router.navigate(detailLink({ to: itemPath(item), replace }));
	};
}

function WorkList({
	where,
	itemPath,
	children,
}: Pick<PanelProps, "where" | "itemPath"> & {
	children: (openPerson: (path: string) => void, close: () => void) => ReactElement;
}) {
	const close = useDismissDetail();
	const router = useRouter();
	const detailLink = useDetailLink();
	const openItem = useOpenItem(itemPath, true);
	function openPerson(path: string) {
		void router.navigate(detailLink({ to: path, replace: true }));
	}
	return (
		<div data-agent-hidden className="@container/where">
			<div className="grid items-start gap-5 @3xl/where:grid-cols-[13rem_minmax(0,1fr)]">
				<Where
					{...where}
					onChange={(value) => {
						close?.();
						where.onChange(value);
					}}
				/>
				<div className="min-w-0">
					<OpenItem value={openItem}>{children(openPerson, () => close?.())}</OpenItem>
				</div>
			</div>
		</div>
	);
}

function PersonDetail({
	person,
	starts,
	itemPath,
}: {
	person: Person;
	starts: Date[];
	itemPath: PanelProps["itemPath"];
}) {
	const openItem = useOpenItem(itemPath);
	return (
		<OpenItem value={openItem}>
			<PersonWork person={person} starts={starts} />
		</OpenItem>
	);
}

/** Each row comes from the workspace read. A name or handle is never proof of a shared account. */
function WorkPanels({
	data,
	where,
	workspaceSlug,
	itemPath,
	itemAt,
	view = "people",
	onViewChange,
	onPeriodChange,
}: PanelProps) {
	const [search, setSearch] = useState("");
	const [waiting, setWaiting] = useState(false);
	const [itemSearch, setItemSearch] = useState("");
	const itemsView = view === "timeline";
	const query = (itemsView ? itemSearch : search).trim().toLowerCase();
	const rows = data.people.filter(
		(row) =>
			(!waiting || row.current.some((item) => item.request)) &&
			[row.name, ...row.accounts.flatMap((account) => [account.nativeLabel, account.title])].some(
				(name) => name?.toLowerCase().includes(query) === true,
			),
	);
	const items = data.items.filter(
		(entry) =>
			(!waiting || entry.request !== undefined) &&
			[entry.latest.reference, ...entry.related.map((link) => link.reference)].some((reference) =>
				[refText(reference, "named"), placeName(reference)].some(
					(word) => word?.toLowerCase().includes(query) === true,
				),
			),
	);
	const total = itemsView ? data.items.length : data.people.length;
	const shown = itemsView ? items.length : rows.length;
	const noun = itemsView ? ["item", "items"] : ["person", "people"];
	const starts = weekStarts(data.from, data.to);
	const all = [...data.people, ...data.automation];
	const columns = workColumns(data.tools);
	const visible = waiting ? rows : [...rows, ...data.automation];
	function personPath(row: Person) {
		return `/w/${encodeURIComponent(workspaceSlug)}/people/${encodeURIComponent(row.key)}`;
	}
	function resolve({ pathname }: { pathname: string }): DetailView | undefined {
		const person = all.find((row) => personPath(row) === pathname);
		if (person) {
			const index = visible.indexOf(person);
			const previous = visible[index - 1];
			const next = index === -1 ? undefined : visible[index + 1];
			return {
				title: person.name,
				navigation: {
					noun: "person",
					previous: previous && { to: personPath(previous) },
					next: next && { to: personPath(next) },
				},
				content: <PersonDetail person={person} starts={starts} itemPath={itemPath} />,
			};
		}
		const selected = itemAt(pathname);
		if (!selected) {
			return;
		}
		return {
			title: refText(selected.reference, "named"),
			titleInContent: true,
			content: <ItemDetail selected={selected} data={data} itemPath={itemPath} />,
		};
	}
	return (
		<Tools value={data.tools}>
			<ShowPlaces value={data.showPlaces}>
				<DetailBoundary mode="list" workspaceSlug={workspaceSlug} resolve={resolve}>
					<WorkList where={where} itemPath={itemPath}>
						{(openPerson, close) => {
							const grid = {
								period: data.period,
								personPath,
								onPerson: (row: Person) => openPerson(personPath(row)),
								columns,
								repeated: ambiguousKeys(all.map((row) => row.name)),
								waiting,
							};
							return (
								<Tabs<WorkspaceActivityView>
									value={view}
									onValueChange={(next) => {
										if (next !== null) {
											close();
											onViewChange?.(next);
										}
									}}
								>
									<div className="@container/activity flex flex-wrap items-center justify-between gap-2">
										<ActivityTabs />
										<ActivityPeriodPicker
											period={data.period}
											updating={false}
											onPeriodChange={(period) => {
												close();
												onPeriodChange(period);
											}}
										/>
									</div>
									<TabsContent value="trends">
										<ToolTrends data={data} starts={starts} />
									</TabsContent>
									{view !== "trends" && (
										<TabsContent value={view}>
											<div className="space-y-4">
												{data.latest.length > 0 && (
													<Collapsible>
														<CollapsibleSummary>
															{data.since ? "Since you last looked" : "Latest"}
														</CollapsibleSummary>
														<CollapsibleContent>
															<ul className="divide-y border-y">
																{data.latest.map((item) => (
																	<li
																		className="flex flex-wrap items-center gap-x-3 gap-y-1 py-1.5 text-sm"
																		key={refKey(item.reference)}
																	>
																		<span className="font-medium">{item.name}</span>
																		<span className="inline-flex text-xs text-muted-foreground">
																			<EventMark event={item} showLabel />
																		</span>
																		<WorkTitle item={item.reference} />
																		<span className="ms-auto text-xs text-muted-foreground">
																			<RelativeTime value={item.occurredAt} />
																		</span>
																	</li>
																))}
															</ul>
														</CollapsibleContent>
													</Collapsible>
												)}
												<div className="flex flex-wrap items-center gap-2">
													<span
														className="me-auto text-sm font-medium"
														role="status"
														aria-label="Results"
													>
														{(query !== "" || waiting) && `${formatNumber(shown)} of `}
														{formatNumber(total)} {total === 1 ? noun[0] : noun[1]}
													</span>
													<span className="text-xs text-muted-foreground">
														Latest activity first
													</span>
													{data.people.some((row) => row.current.some((item) => item.request)) && (
														<Toggle
															variant="outline"
															size="sm"
															pressed={waiting}
															onPressedChange={setWaiting}
														>
															Waiting for a review
														</Toggle>
													)}
													<SearchInput
														className="w-full sm:w-64"
														placeholder={itemsView ? "Search items" : "Search people"}
														aria-label={itemsView ? "Search items" : "Search people"}
														value={itemsView ? itemSearch : search}
														onChange={(event) =>
															(itemsView ? setItemSearch : setSearch)(event.target.value)
														}
													/>
												</div>
												{itemsView &&
													(items.length > 0 ? (
														<ItemList
															key={JSON.stringify([query, waiting])}
															items={items}
															since={data.since}
														/>
													) : (
														<p className="text-sm text-muted-foreground">
															{query ? "No items match your search." : "No items in this range."}
														</p>
													))}
												{!itemsView &&
													(rows.length > 0 ? (
														<PeopleGrid {...grid} rows={rows} label="People" />
													) : (
														<p className="text-sm text-muted-foreground">
															{query
																? "No people match your search."
																: "No activity from people in this range."}
														</p>
													))}
												{!itemsView && !waiting && data.automation.length > 0 && (
													<section className="space-y-3 pt-4">
														<h2 className="font-medium">Automation</h2>
														<PeopleGrid {...grid} rows={data.automation} label="Automation" />
													</section>
												)}
											</div>
										</TabsContent>
									)}
								</Tabs>
							);
						}}
					</WorkList>
				</DetailBoundary>
			</ShowPlaces>
		</Tools>
	);
}

function ItemDetail({
	data,
	selected,
	itemPath,
}: Pick<PanelProps, "data" | "itemPath"> & { selected: ReadyItem }) {
	const openItem = useOpenItem(itemPath);
	const group = data.connected.find((set) =>
		set.some((other) => refKey(selected.reference) === refKey(other)),
	);

	return (
		<WorkItemDetails
			frame="panel"
			state={{
				...selected,
				links:
					group
						?.filter((other) => refKey(other) !== refKey(selected.reference))
						.map((reference) => ({
							reference,
							label: "Related",
							link: <InlineLink className="w-full" onClick={() => openItem(reference)} />,
						})) ?? [],
			}}
		/>
	);
}
