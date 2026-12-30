import { Link, useSearch } from "@tanstack/react-router";
import { cn } from "cn";
import { startOfDay, startOfWeek, subDays, formatDistance } from "date-fns";
import { millisecondsInWeek } from "date-fns/constants";
import { HistoryIcon, XIcon } from "lucide-react";
import { type ReactElement, createContext, use, useState } from "react";
import { BarChart, Bar, XAxis, YAxis } from "recharts";
import type { CheckState, ProviderReference, VisibleReference, WorkItem } from "@/api/types.gen";

import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { parseDetailStack, stackInSearch } from "@/components/patterns/details/drawer/detail-stack";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { BAR_RADIUS, MAX_BAR_SIZE, TRACK_FILL } from "@/components/patterns/metrics/bar-chart";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { PersonAvatar } from "@/components/ui/avatar";
import { Button } from "@/components/ui/button";
import { ChartContainer } from "@/components/ui/chart";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { CopyButton } from "@/components/ui/copy-button";
import { InlineLink } from "@/components/ui/inline-link";
import { SearchInput } from "@/components/ui/input-group";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Pagination } from "@/components/ui/pagination";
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

import type { PanelState } from "@/lib/panel-state";
import { PeopleSkeletonRows } from "./PeopleSkeletonRows";

import { useNow } from "@/hooks/use-now";
import type { ActivityMeasure, LibraryAdapter } from "@/integrations/define-integration";
import { ItemReference, ItemScope } from "@/integrations/items/ItemReference";
import { placeName, refKey, refText } from "@/integrations/items/ladder";
import { WorkCheck } from "@/integrations/items/WorkCheck";
import { Where, type WhereProps } from "@/integrations/places/Where";
import { useArtwork, useWorkGlyph } from "@/integrations/registry";
import { settingsLink } from "@/lib/commands/settings-pages";
import { formatDate, formatUtcShortDay } from "@/lib/dates";

import { address } from "@/lib/external-address";
import { isAvailableReference } from "@/lib/item-reference";

import { formatNumber } from "@/lib/numbers";

import { WorkReference, WorkRow } from "@/integrations/items/WorkRow";
import { useActivityGrammar } from "./activity-grammar";
import { ACTIVITY_KINDS } from "./activity-kind-defs";
import { ambiguousKeys } from "./activity-options";
import type { ActivityPeriod } from "./activity-period";
import { ACTIVITY_RANGE_DEFS } from "./activity-range";
import { personLevel, type WorkspaceActivityView } from "./activity-search";
import { weekStarts } from "./activity-tally";
import { ActivityPeriodPicker } from "./ActivityPeriodPicker";
import { ActivityTabs } from "./ActivityViews";

import { activityEvent } from "./timeline-events";

interface WorkEvent {
	authorKey?: string;
	placeKey?: string;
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
interface WorkWeek {
	start: Date;
	items: { reference: VisibleReference; kind: string }[];
}
interface Person {
	key: string;
	name: string;
	own: boolean;
	linkAccount?: string;
	accounts: VisibleReference[];
	lastWork?: WorkEvent;
	weekly?: Record<string, WorkWeek[]>;
	current: {
		work?: WorkItem;
		placeKey?: string;
		reference: VisibleReference;
		state?: string;
		checks?: CheckState;
		request?: ReviewRequest;
	}[];
	cells: { provider: string; kind: string; items: CountedWork[]; query?: string }[];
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

interface WorkLinks {
	personLink: (key: string) => ReactElement;
	itemLink: (id: string) => ReactElement;
	placeLink: (key: string) => ReactElement;
	listLink: (query: string) => ReactElement;
}
export const workspaceLinks: WorkLinks = {
	personLink: (key) => <DetailStackLink entry={personLevel(key)} />,
	itemLink: (id) => <DetailStackLink entry={{ kind: "item", id }} />,
	placeLink: (id) => <DetailStackLink entry={{ kind: "place", id }} />,
	listLink: (id) => <DetailStackLink entry={{ kind: "list", id }} />,
};
const Links = createContext(workspaceLinks);
const Tools = createContext<readonly LibraryAdapter[]>([]);
const ShowPlaces = createContext(false);

function WorkTitle({
	onFollow,
	item,
	includePlace = true,
	compact = false,
}: {
	item: ProviderReference;
	onFollow?: () => void;
	includePlace?: boolean;
	compact?: boolean;
}) {
	const showPlace = use(ShowPlaces);
	const { itemLink } = use(Links);
	if (!isAvailableReference(item) || item.itemId === undefined) {
		return <ItemReference to={item} level="named" />;
	}
	return (
		<InlineLink
			render={itemLink(item.itemId)}
			onClick={onFollow}
			className="max-w-full min-w-0"
			title={compact ? refText(item, "named") : undefined}
		>
			<span className={compact ? "block truncate" : undefined}>
				<ItemReference to={item} level="named" interactive={false} />
			</span>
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
}: {
	row: Person;

	repeated: boolean;
	selected: boolean;
}) {
	const { accounts, name } = row;
	const { personLink } = use(Links);
	const tools = use(Tools);
	const Mark =
		accounts.length === 1
			? tools.find((tool) => tool.provider === accounts[0]?.origin.provider)?.mark
			: undefined;
	const handles = [
		...new Set(
			accounts
				.map((account) => account.nativeLabel)
				.filter((handle) => handle !== name || repeated),
		),
	].join(" · ");
	return (
		<div className="relative flex items-center gap-2">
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
					<InlineLink
						render={personLink(row.key)}
						className="min-w-0 after:absolute after:inset-0"
						title={name}
					>
						<span className="block truncate">{name}</span>
					</InlineLink>
					{selected && <span className="sr-only">Selected person</span>}
					{row.own && <span className="shrink-0 text-xs text-muted-foreground">You</span>}
				</div>
				<div className="flex items-center gap-1 text-xs text-muted-foreground">
					{handles !== "" && (repeated || accounts.length > 1) && (
						<span className="truncate" title={handles}>
							{handles}
						</span>
					)}
					{row.own && row.linkAccount !== undefined && (
						<InlineLink
							size="xs"
							tone="muted"
							lines={1}
							className="relative"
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
	const tools = use(Tools);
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
				<h3 className="font-medium">Working on · {formatNumber(person.current.length)}</h3>
				{person.current.length === 0 && <p className="text-muted-foreground">No open work</p>}
				{person.current.map((item) => (
					<CurrentItem item={item} key={refKey(item.reference)} />
				))}
			</section>
			<section className="space-y-2">
				<h3 className="font-medium">Last activity</h3>
				{person.lastWork ? (
					<LastWork event={person.lastWork} />
				) : (
					<p className="text-muted-foreground">No activity</p>
				)}
			</section>
			{person.events.length > 0 && (
				<section className="border-t pt-4">
					<h3 className="mb-2 font-medium">Weekly activity</h3>
					<PersonActivity person={person} />
					<Weeks row={person} starts={starts} />
				</section>
			)}
			{placesOf(person).length > 0 && (
				<section className="space-y-2 border-t pt-4">
					<h3 className="font-medium">{placeHeading(tools)}</h3>
					<PersonPlaces row={person} expanded />
				</section>
			)}
		</div>
	);
}

function PersonActivity({ person }: { person: Person }) {
	const tools = use(Tools);
	return (
		<div className="mb-3 space-y-2 text-xs">
			{tools.map((tool) => {
				const events = person.events.filter((event) => event.provider === tool.provider);
				if (events.length === 0) {
					return null;
				}
				const opened = events.filter((event) => event.kind === "PULL_REQUEST_OPENED").length;
				const merged = events.filter((event) => event.kind === "PULL_REQUEST_MERGED").length;
				const helped = new Set(
					events.flatMap((event) =>
						event.kind.startsWith("REVIEW_") &&
						event.authorKey !== undefined &&
						event.authorKey !== person.key
							? [event.authorKey]
							: [],
					),
				);
				const values = person.weekly?.[tool.provider];
				return (
					<div key={tool.provider} className="flex flex-wrap items-center gap-x-2 gap-y-1">
						<tool.mark aria-label={tool.name} size={14} />
						{(opened > 0 || merged > 0) && (
							<span>
								{tool.provider === "GITLAB" ? "Merge requests" : "Pull requests"} ·{" "}
								{formatNumber(opened)} opened · {formatNumber(merged)} merged
							</span>
						)}
						{helped.size > 0 && (
							<span>
								{formatNumber(helped.size)} {helped.size === 1 ? "person" : "people"} helped
							</span>
						)}
						{values && (
							<span className="basis-full text-muted-foreground tabular-nums">
								Last 12 weeks · {values.map((week) => formatNumber(week.items.length)).join(" · ")}
							</span>
						)}
					</div>
				);
			})}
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
	query,
	trigger,
	items,
	title,
	measure,
	tool,
}: {
	trigger?: ReactElement;
	query?: string;
	items: CountedWork[];
	title: string;
	measure: ActivityMeasure;
	tool: LibraryAdapter;
}) {
	const { listLink } = use(Links);
	const amount = formatNumber(items.length);
	const links = items.flatMap(({ reference }) =>
		isAvailableReference(reference) && reference.url !== undefined ? [reference.url] : [],
	);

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
					<span className="@4xl/people:hidden">
						<CountIcon measure={measure} tool={tool} />
					</span>
					<span className="min-w-[2ch] text-end font-normal tabular-nums">{amount}</span>
				</PopoverTrigger>
			)}
			<PopoverContent data-agent-hidden className="w-96">
				<div className="flex items-center gap-2">
					<PopoverTitle className="flex-1">
						{title}
						{!trigger && ` · ${amount}`}
					</PopoverTitle>
					{links.length > 0 && <CopyButton aria-label="Copy links" value={links.join("\n")} />}
					<PopoverClose render={<Button variant="ghost" size="icon-sm" aria-label="Close" />}>
						<XIcon aria-hidden />
					</PopoverClose>
				</div>
				<ItemScope items={items.map((item) => item.reference)}>
					<ul className="max-h-[50dvh] divide-y overflow-y-auto">
						{items.map(({ reference: item, review }, index) => (
							<li className="py-2" key={index}>
								<WorkTitle item={item} onFollow={() => setOpen(false)} />
								{review && (
									<div className="mt-1 flex items-center gap-1.5 ps-5 text-xs text-muted-foreground">
										{review.author && (
											<>
												<PersonAvatar size="sm" person={review.author} />
												<span className="min-w-0">{review.author.name}</span> ·{" "}
											</>
										)}
										<EventMark event={review.event} showLabel />
									</div>
								)}
							</li>
						))}
					</ul>
				</ItemScope>
				{query !== undefined && (
					<InlineLink render={listLink(query)} onClick={() => setOpen(false)}>
						Open list
					</InlineLink>
				)}
			</PopoverContent>
		</Popover>
	);
}

function waitingLabel(request: ReviewRequest) {
	return request.reviewer === undefined
		? "Review requested"
		: `Review requested from ${request.reviewer}`;
}
function CurrentItem({ item }: { item: Person["current"][number] }) {
	const links = use(Links);
	const now = useNow();
	const { request } = item;
	return (
		<div>
			{item.work ? (
				<WorkRow viewer="member" item={item.work} {...links} />
			) : (
				<>
					<WorkTitle item={item.reference} />
					<div className="flex flex-wrap items-center gap-2 text-xs text-muted-foreground">
						{item.state}
						{item.checks && <WorkCheck work={item} />}
					</div>
				</>
			)}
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
function CurrentWork({ items, person }: { items: Person["current"]; person: Person }) {
	const links = use(Links);
	const { personLink } = links;
	const first = items[0];
	if (!first) {
		return null;
	}
	return (
		<div className="min-w-0 whitespace-normal">
			{first.work ? (
				<div className="truncate">
					<WorkReference viewer="member" item={first.work} {...links} hidePlace />
				</div>
			) : (
				<WorkTitle item={first.reference} includePlace={false} compact />
			)}
			<div className="flex items-center gap-x-2 ps-5 text-xs text-muted-foreground">
				<span className="truncate" title={first.request && waitingLabel(first.request)}>
					{first.state ?? (first.request ? "Review requested" : first.reference.state?.name)}
				</span>
				{items.length > 1 && (
					<InlineLink
						size="xs"
						className="shrink-0"
						render={personLink(person.key)}
						aria-label={`+${formatNumber(items.length - 1)} more open work for ${person.name}`}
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
	return tools.map((tool) => ({
		tool,
		measures: (tool.activityMeasures ?? []).map((measure) => {
			if (measure.kind === "scm.pull_request_review") {
				return { ...measure, label: "Code reviews" };
			}
			if (measure.kind === "chat.thread") {
				return { ...measure, label: "Messages" };
			}
			return measure;
		}),
	}));
}

function LastWork({
	event,
	compact = false,
	repeatsCurrent = false,
}: {
	event: WorkEvent;
	compact?: boolean;
	repeatsCurrent?: boolean;
}) {
	const { placeLink } = use(Links);
	const place = use(ShowPlaces) && !compact ? placeName(event.reference) : undefined;
	return (
		<div className="min-w-0 whitespace-normal">
			<div className={repeatsCurrent ? "@max-4xl/people:hidden" : undefined}>
				<WorkTitle item={event.reference} includePlace={false} compact={compact} />
			</div>
			<div className={cn("ps-5 text-xs text-muted-foreground", compact && "truncate")}>
				<EventMark event={event} textOnly /> · <RelativeTime value={event.occurredAt} />
				{place !== undefined && (
					<>
						{" "}
						·{" "}
						{event.placeKey === undefined ? (
							place
						) : (
							<InlineLink tone="muted" render={placeLink(event.placeKey)}>
								{place}
							</InlineLink>
						)}
					</>
				)}
			</div>
		</div>
	);
}
function WeeklyBars({ weeks, tool, person }: { weeks: WorkWeek[]; tool: string; person: string }) {
	const peak = Math.max(...weeks.map((week) => week.items.length));
	const [open, setOpen] = useState(false);
	const [selected, setSelected] = useState<Date>();
	const title = `${person} · ${tool} · Weekly activity`;
	const current =
		weeks.find((week) => week.start.getTime() === selected?.getTime()) ??
		[...weeks].reverse().find((week) => week.items.length > 0);
	if (!current) {
		return null;
	}
	return (
		<Popover presentation="auto" open={open} onOpenChange={setOpen}>
			<PopoverTrigger
				aria-label={`${title} · 12 weeks`}
				title={title}
				className="block w-full max-w-24 cursor-pointer"
			>
				<svg
					aria-hidden
					className="h-5 w-full py-1 text-chart-3 hover:text-foreground"
					viewBox="0 0 48 14"
					preserveAspectRatio="none"
				>
					{weeks.map((week, index) => {
						const height = Math.max(1, (14 * week.items.length) / peak);
						return (
							<g key={week.start.getTime()} onPointerDown={() => setSelected(week.start)}>
								<rect x={index * 4} width={4} height={14} fill="transparent" />
								<rect
									x={index * 4}
									y={14 - height}
									width={3}
									height={height}
									rx={0.75}
									fill="currentColor"
								/>
							</g>
						);
					})}
				</svg>
			</PopoverTrigger>
			<PopoverContent data-agent-hidden className="w-96">
				<PopoverTitle>{title}</PopoverTitle>
				<div className="flex flex-wrap gap-1">
					{weeks.map((week) => (
						<Button
							key={week.start.getTime()}
							size="xs"
							variant={current === week ? "secondary" : "ghost"}

							title={formatUtcShortDay(week.start)}
							aria-label={`${formatNumber(week.items.length)} · Week of ${formatUtcShortDay(week.start)}`}
							onClick={() => setSelected(week.start)}
						>
							{formatNumber(week.items.length)}
						</Button>
					))}
				</div>
				<h4 className="text-sm font-medium">
					Week of {formatUtcShortDay(current.start)} · {formatNumber(current.items.length)}
				</h4>
				{current.items.length === 0 && (
					<p className="text-sm text-muted-foreground">No activity in this period</p>
				)}
				<ul className="max-h-[45dvh] divide-y overflow-y-auto">
					{current.items.map(({ reference, kind }, i) => (
						<li className="py-2" key={i}>
							<WorkTitle item={reference} onFollow={() => setOpen(false)} />
							{kind === "scm.pull_request_review" && (
								<span className="block text-xs text-muted-foreground">Code review</span>
							)}
						</li>
					))}
				</ul>
			</PopoverContent>
		</Popover>
	);
}

function placesOf(row: Person) {
	const places = new Map<string, { provider: string; name: string; key?: string }>();
	for (const { reference, placeKey: key } of [...row.current, ...row.events]) {
		const name = placeName(reference);
		if (name === undefined) {
			continue;
		}
		const { provider } = reference.origin;

		places.set(`${provider}:${key ?? name}`, { provider, name, key });
	}
	return [...places.values()];
}

function PersonPlaces({ row, expanded = false }: { row: Person; expanded?: boolean }) {
	const tools = use(Tools);
	const { placeLink, personLink } = use(Links);
	const places = placesOf(row);
	return (
		<div className="min-w-0 space-y-0.5 text-xs">
			{places.slice(0, expanded ? undefined : 2).map(({ provider, name, key }, index) => {
				const tool = tools.find((candidate) => candidate.provider === provider);
				const label = (
					<span dir="rtl" className="block truncate text-left">
						<bdi>{name}</bdi>
					</span>
				);
				return (
					<div
						key={`${provider}:${key ?? name}`}
						className="flex min-w-0 items-center gap-1 overflow-hidden"
						title={name}
					>
						{tool && <tool.mark size={13} className="shrink-0" aria-label={tool.name} />}
						{key === undefined ? (
							label
						) : (
							<InlineLink
								className="block min-w-0 overflow-hidden"
								size="xs"
								tone="muted"
								render={placeLink(key)}
							>
								{label}
							</InlineLink>
						)}
						{!expanded && index === 1 && places.length > 2 && (
							<InlineLink
								className="shrink-0"
								size="xs"
								render={personLink(row.key)}
								aria-label={`+${formatNumber(places.length - 2)} · All repositories and channels for ${row.name}`}
							>
								+{formatNumber(places.length - 2)}
							</InlineLink>
						)}
					</div>
				);
			})}
		</div>
	);
}

function PeopleGrid({
	noActivityLabel,
	selectedKey,
	rows,
	label,
	columns,
	repeated,
}: {
	noActivityLabel?: string;
	selectedKey?: string;
	rows: Person[];
	label: string;
	columns: ReturnType<typeof workColumns>;
	repeated: Set<string>;
}) {
	const showPlaces = use(ShowPlaces);
	const single = columns.length === 1;

	return (
		<Table
			bordered
			aria-label={label}
			containerClassName="@container/people"
			className="table-fixed [--cell-inset:--spacing(2)] @max-4xl/people:block"
		>
			<TableHeader className="@max-4xl/people:sr-only">
				<TableRow variant="static">
					<TableHead className="w-[16%]">Person</TableHead>
					<TableHead className="w-[19%]">Working on</TableHead>
					{columns.map(({ tool, measures }) => (
						<TableHead
							key={tool.provider}
							colSpan={measures.length}
							className="px-0 py-1 text-center"
						>
							{!single && (
								<div className="flex items-center justify-center gap-1 text-xs" title={tool.name}>
									<tool.mark size={13} aria-label={tool.name} />
									<span className={measures.length === 1 ? "sr-only" : undefined}>{tool.name}</span>
								</div>
							)}
							<div className="flex items-center">
								{measures.map((measure) => (
									<span
										className="@container/measure flex min-w-0 flex-1 flex-col items-center justify-center"
										key={measure.kind}
										title={measure.label}
									>
										<CountIcon tool={tool} measure={measure} />
										<span
											className={
												single
													? "whitespace-normal"
													: "sr-only @min-[4.5rem]/measure:not-sr-only @min-[4.5rem]/measure:text-xs @min-[4.5rem]/measure:whitespace-normal"
											}
										>
											{measure.label}
										</span>
									</span>
								))}
							</div>
						</TableHead>
					))}
					{showPlaces && (
						<TableHead className="w-[15%] whitespace-normal">
							{placeHeading(columns.map((column) => column.tool))}
						</TableHead>
					)}
					<TableHead className="w-[19%]">Last activity</TableHead>
				</TableRow>
			</TableHeader>
			<TableBody className="@max-4xl/people:block">
				{rows.map((row) => {
					const { lastWork, current } = row;
					const selected = selectedKey === row.key;
					return (
						<TableRow
							className="@max-4xl/people:flex @max-4xl/people:flex-wrap @max-4xl/people:items-center"
							key={row.key}
							variant={(selectedKey === undefined ? row.own : selected) ? "highlighted" : "default"}
						>
							<TableCell className="py-1 @max-4xl/people:block @max-4xl/people:w-full">
								<Identity row={row} selected={selected} repeated={repeated.has(row.name)} />
							</TableCell>
							<TableCell className="py-1 @max-4xl/people:block @max-4xl/people:w-full @max-4xl/people:empty:hidden">
								<CurrentWork items={current} person={row} />
							</TableCell>
							{columns.map(({ tool, measures }) => {
								const cells = measures.map((measure) =>
									row.cells.find(
										(cell) =>
											cell.provider === tool.provider &&
											cell.kind === measure.kind &&
											cell.items.length > 0,
									),
								);
								const values = row.weekly?.[tool.provider];
								return (
									<TableCell
										key={tool.provider}
										colSpan={measures.length}
										className="px-0 py-1 @max-4xl/people:block @max-4xl/people:px-2 @max-4xl/people:empty:hidden"
									>
										{(cells.some(Boolean) || values !== undefined) && (
											<div className="flex flex-col items-center @max-4xl/people:flex-row @max-4xl/people:gap-1">
												<span className="@4xl/people:hidden">
													<tool.mark size={14} aria-label={tool.name} />
												</span>
												<div className="flex w-full items-center @max-4xl/people:w-auto">
													{measures.map((measure, index) => {
														const cell = cells[index];
														return (
															<span
																key={measure.kind}
																className="flex min-w-0 flex-1 justify-center @max-4xl/people:empty:hidden"
															>
																{cell && (
																	<WorkCount
																		tool={tool}
																		measure={measure}
																		items={cell.items}
																		query={cell.query}
																		title={`${row.name} · ${tool.name} · ${measure.label}`}
																	/>
																)}
															</span>
														);
													})}
												</div>
												{values && (
													<div className="flex w-full justify-center px-1 @max-4xl/people:w-16">
														<WeeklyBars weeks={values} tool={tool.name} person={row.name} />
													</div>
												)}
											</div>
										)}
									</TableCell>
								);
							})}
							{showPlaces && (
								<TableCell className="py-1 @max-4xl/people:block @max-4xl/people:w-full">
									<PersonPlaces row={row} />
								</TableCell>
							)}
							<TableCell className="py-1 @max-4xl/people:block @max-4xl/people:w-full">
								{lastWork && (
									<LastWork
										event={lastWork}
										compact
										repeatsCurrent={
											current[0] !== undefined &&
											refKey(current[0].reference) === refKey(lastWork.reference)
										}
									/>
								)}
								{!lastWork && row.events.length === 0 && row.cells.length === 0 && (
									<span className="text-xs whitespace-normal text-muted-foreground">
										{noActivityLabel ?? "No activity"}
									</span>
								)}
							</TableCell>
						</TableRow>
					);
				})}
			</TableBody>
		</Table>
	);
}

function placeHeading(tools: readonly LibraryAdapter[]) {
	const kinds = new Map([
		["GITHUB", "Repositories"],
		["GITLAB", "Projects"],
		["SLACK", "Channels"],
		["OUTLINE", "Collections"],
		["FIGMA", "Projects"],
	]);
	const names = [...new Set(tools.flatMap((tool) => kinds.get(tool.provider) ?? []))];
	const [first, second] = names;
	if (names.length === 2 && first !== undefined && second !== undefined) {
		return `${first} and ${second.toLowerCase()}`;
	}
	if (names.length > 2) {
		return "Repositories and channels";
	}
	return first ?? "Repositories";
}

export function latestActivityFirst(a: Person, b: Person) {
	return (
		(b.lastWork?.occurredAt.getTime() ?? 0) - (a.lastWork?.occurredAt.getTime() ?? 0) ||
		a.name.localeCompare(b.name)
	);
}

export interface WorkspacePeopleListProps extends WorkLinks {
	allPeopleLink?: ReactElement;
	limit?: number;
	state: PanelState<
		Pick<WorkspacePeople, "people" | "automation" | "tools" | "showPlaces"> & {
			emptyMessage?: string;
			coverage?: { completeRepositories: number; totalRepositories: number };
			stale?: boolean;
			noActivityLabel?: string;
		}
	>;
	selectedKey?: string;
}

/** The page owns the scope and the open path. The read supplies one row per identity. */
export function WorkspacePeopleList({
	state,
	selectedKey,

	allPeopleLink,
	limit = 8,
	...links
}: WorkspacePeopleListProps) {
	const [search, setSearch] = useState("");
	const [byName, setByName] = useState(false);
	const [waiting, setWaiting] = useState(false);
	const [page, setPage] = useState(1);
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Loading people…">
				<Table bordered aria-label="People">
					<TableBody>
						<PeopleSkeletonRows />
					</TableBody>
				</Table>
			</LoadingRegion>
		);
	}
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				title="We could not load people"
				error={state.error}
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	const { people, automation, tools, showPlaces, noActivityLabel, coverage } = state;
	const overview = allPeopleLink !== undefined;
	const query = overview ? "" : search.trim().toLowerCase();
	const requestsOnly = !overview && waiting;
	const matches = (row: Person) =>
		[row.name, ...row.accounts.flatMap((account) => [account.nativeLabel, account.title])].some(
			(name) => name?.toLowerCase().includes(query) === true,
		);
	const rows = people.filter((row) =>
		overview
			? row.lastWork !== undefined
			: matches(row) && (!requestsOnly || row.current.some((item) => item.request)),
	);
	rows.sort(!overview && byName ? (a, b) => a.name.localeCompare(b.name) : latestActivityFirst);
	const bots = overview || requestsOnly ? [] : automation.filter(matches);
	if (overview && rows.length === 0) {
		return null;
	}
	const peoplePerPage = 25;
	const pages = Math.ceil(rows.length / peoplePerPage);
	const activePage = Math.max(1, Math.min(page, pages));
	const offset = overview ? 0 : (activePage - 1) * peoplePerPage;
	const visible = rows.slice(offset, offset + (overview ? limit : peoplePerPage));
	const grid = {
		columns: workColumns(tools).filter((column) => column.measures.length > 0),
		selectedKey,

		noActivityLabel,
		repeated: ambiguousKeys([...people, ...bots].map((row) => row.name)),
	};
	return (
		<Links value={links}>
			<Tools value={tools}>
				<ShowPlaces value={showPlaces}>
					<div data-agent-hidden className="@container/list space-y-3">
						{coverage && coverage.completeRepositories < coverage.totalRepositories && (
							<p className="text-sm text-muted-foreground">
								{formatNumber(coverage.completeRepositories)} of{" "}
								{formatNumber(coverage.totalRepositories)} repositories
							</p>
						)}
						{state.stale === true && (
							<p role="status" className="text-sm text-muted-foreground">
								Activity may be out of date.
							</p>
						)}
						{!overview && (
							<div className="flex flex-wrap items-center gap-2">
								<span className="me-auto text-sm font-medium" role="status" aria-label="Results">
									{(query || requestsOnly) && `${formatNumber(rows.length)} of `}
									{formatNumber(people.length)} {people.length === 1 ? "person" : "people"}
								</span>
								<Toggle
									variant="outline"
									size="sm"
									title="Order by name"
									pressed={byName}
									onPressedChange={(next) => {
										setByName(next);
										setPage(1);
									}}
								>
									Name
								</Toggle>
								{people.some((row) => row.current.some((item) => item.request)) && (
									<Toggle
										variant="outline"
										size="sm"
										pressed={waiting}
										onPressedChange={(next) => {
											setWaiting(next);
											setPage(1);
										}}
									>
										Review requested
									</Toggle>
								)}
								<SearchInput
									className="w-full @2xl/list:w-64"
									placeholder="Search people"
									aria-label="Search people"
									value={search}
									onChange={(event) => {
										setSearch(event.target.value);
										setPage(1);
									}}
								/>
							</div>
						)}
						{visible.length > 0 ? (
							<PeopleGrid
								{...grid}
								rows={
									requestsOnly
										? visible.map((row) => ({
												...row,
												current: row.current.filter((item) => item.request),
											}))
										: visible
								}
								label="People"
							/>
						) : (
							<p className="text-sm text-muted-foreground">
								{query || requestsOnly ? "No matching people" : (state.emptyMessage ?? "No people")}
							</p>
						)}
						{allPeopleLink ? (
							<InlineLink render={allPeopleLink}>
								All {formatNumber(people.length)} {people.length === 1 ? "person" : "people"}
							</InlineLink>
						) : (
							pages > 1 && (
								<Pagination
									aria-label="People pages"
									page={activePage}
									pageCount={pages}
									onPageChange={setPage}
								/>
							)
						)}
						{bots.length > 0 && (
							<section className="space-y-3 pt-4">
								<h2 className="font-medium">Automation</h2>
								<PeopleGrid {...grid} rows={bots} label="Automation" />
							</section>
						)}
					</div>
				</ShowPlaces>
			</Tools>
		</Links>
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
interface PanelProps {
	data: WorkspacePeople;
	where: WhereProps;
	view?: WorkspaceActivityView;
	onViewChange?: (view: WorkspaceActivityView) => void;
	onPeriodChange: (period: ActivityPeriod) => void;
}
export function WorkspacePeopleTable(props: PanelProps) {
	return <WorkPanels key={props.where.value} {...props} />;
}

export function WorkspacePersonWork({
	data,
	person,
}: Pick<PanelProps, "data"> & { person: Person }) {
	return (
		<Tools value={data.tools}>
			<ShowPlaces value={data.showPlaces}>
				<PersonWork person={person} starts={weekStarts(data.from, data.to)} />
			</ShowPlaces>
		</Tools>
	);
}

/** Each row comes from the workspace read. A name or handle is never proof of a shared account. */
function WorkPanels({ data, where, view = "people", onViewChange, onPeriodChange }: PanelProps) {
	const [waiting, setWaiting] = useState(false);
	const [itemSearch, setItemSearch] = useState("");
	const itemsView = view === "timeline";
	const query = itemSearch.trim().toLowerCase();
	const items = data.items.filter(
		(entry) =>
			(!waiting || entry.request !== undefined) &&
			[entry.latest.reference, ...entry.related.map((link) => link.reference)].some((reference) =>
				[refText(reference, "named"), placeName(reference)].some(
					(word) => word?.toLowerCase().includes(query) === true,
				),
			),
	);
	const total = data.items.length;
	const shown = items.length;
	const noun = ["item", "items"];
	const starts = weekStarts(data.from, data.to);
	const selectedKey = useSearch({
		strict: false,
		select: (params) => parseDetailStack(stackInSearch(params.detail), ["person"]).at(-1)?.id,
	});
	return (
		<Tools value={data.tools}>
			<ShowPlaces value={data.showPlaces}>
				<div data-agent-hidden className="@container/where">
					<div className="grid items-start gap-5 @3xl/where:grid-cols-[13rem_minmax(0,1fr)]">
						<Where {...where} />
						<div className="min-w-0">
							<Tabs<WorkspaceActivityView>
								value={view}
								onValueChange={(next) => {
									if (next !== null) {
										onViewChange?.(next);
									}
								}}
							>
								<div className="@container/activity flex flex-wrap items-center justify-between gap-2">
									<ActivityTabs />
									<ActivityPeriodPicker
										period={data.period}
										updating={false}
										onPeriodChange={onPeriodChange}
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
											{itemsView && (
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
														placeholder="Search items"
														aria-label="Search items"
														value={itemSearch}
														onChange={(event) => setItemSearch(event.target.value)}
													/>
												</div>
											)}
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
											{!itemsView && (
												<WorkspacePeopleList
													{...workspaceLinks}
													selectedKey={selectedKey}
													state={{
														status: "ready",
														people: data.people,
														automation: data.automation,
														tools: data.tools,
														showPlaces: data.showPlaces,
														noActivityLabel:
															data.period.kind === "preset" && data.period.preset !== "all"
																? `No activity in ${ACTIVITY_RANGE_DEFS[data.period.preset].inSentence}`
																: undefined,
													}}
												/>
											)}
										</div>
									</TabsContent>
								)}
							</Tabs>
						</div>
					</div>
				</div>
			</ShowPlaces>
		</Tools>
	);
}
