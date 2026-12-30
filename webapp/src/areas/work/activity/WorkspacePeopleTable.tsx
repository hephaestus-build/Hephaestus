import { Link } from "@tanstack/react-router";
import { formatDistance } from "date-fns";
import { millisecondsInWeek } from "date-fns/constants";
import { HistoryIcon, XIcon } from "lucide-react";
import { createContext, use, useState } from "react";
import type { ProviderReference, VisibleReference } from "@/api/types.gen";
import { WorkItemDetails } from "@/areas/work/items/WorkItemDetails";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { PersonAvatar } from "@/components/ui/avatar";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { CopyButton } from "@/components/ui/copy-button";
import {
	Drawer,
	DrawerBody,
	DrawerClose,
	DrawerHeader,
	DrawerTitle,
	DrawerContent,
} from "@/components/ui/drawer";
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
import { useArtwork, useWorkGlyph } from "@/integrations/registry";
import { settingsLink } from "@/lib/commands/settings-pages";
import { formatDate, formatUtcShortDay } from "@/lib/dates";

import { isAvailableReference } from "@/lib/item-reference";
import { formatNumber } from "@/lib/numbers";

import { useActivityGrammar } from "./activity-grammar";
import { ACTIVITY_KINDS } from "./activity-kind-defs";
import { ambiguousKeys } from "./activity-options";
import { ACTIVITY_RANGE_DEFS, type ActivityRange } from "./activity-range";
import type { WorkspaceActivityView } from "./activity-search";
import { weekStarts } from "./activity-tally";
import { ActivityTabs } from "./ActivityViews";

import { activityEvent } from "./timeline-events";

interface WorkEvent {
	reference: VisibleReference;
	occurredAt: Date;
	provider: string;
	kind: string;
}
interface Person {
	key: string;
	name: string;
	own: boolean;
	linkAccount?: string;
	accounts: VisibleReference[];
	lastWork?: WorkEvent;
	current: { reference: VisibleReference; waitingSince?: Date }[];
	cells: { provider: string; kind: string; items: ProviderReference[] }[];
	events: WorkEvent[];
}
export interface WorkspacePeople {
	range: ActivityRange;
	from: Date;
	to: Date;
	latest: (WorkEvent & { name: string })[];
	tools: LibraryAdapter[];
	showPlaces: boolean;
	since?: Date;
	connected: { items: VisibleReference[]; participants: string[] }[];
	people: Person[];
	automation: Person[];
	items: WorkEntry[];
	weeks: { start: Date; provider: string; kind: string; items: VisibleReference[] }[];
}

const Tools = createContext<readonly LibraryAdapter[]>([]);
const ShowPlaces = createContext(false);
const OpenItem = createContext<((item: VisibleReference) => void) | undefined>(undefined);
function NamedWork({ item }: { item: VisibleReference }) {
	const tool = use(Tools).find((candidate) => candidate.provider === item.origin.provider);
	const { icon, ink, label: state } = usePresentation(item);
	const Glyph = tool?.activityMeasures?.find((measure) => measure.kind === item.kind)?.icon ?? icon;
	const { label, suffix, note } = describeRef(item, "named", emptyScope);
	return (
		<span className="flex items-start gap-1 leading-5 whitespace-normal">
			<span className="flex h-5 w-4 shrink-0 items-center justify-center" title={state}>
				<Glyph aria-hidden size={16} className={ink} />
			</span>
			<span>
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
}: {
	item: ProviderReference;
	includePlace?: boolean;
}) {
	const open = use(OpenItem);
	const showPlace = use(ShowPlaces);
	if (!open || !isAvailableReference(item)) {
		return <ItemReference to={item} level="named" />;
	}
	return (
		<InlineLink onClick={() => open(item)}>
			<NamedWork item={item} />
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
	onSelect,
}: {
	row: Person;
	repeated: boolean;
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
		<div className="flex items-center gap-2 @min-6xl/people:w-40">
			<span className="relative shrink-0">
				<PersonAvatar size="sm" person={{ name, avatarUrl: accounts[0]?.avatarUrl }} />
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
					{row.own && <span className="text-xs text-muted-foreground">You</span>}
				</div>
				{(repeated || accounts.length > 1) && (
					<div
						className="text-xs wrap-anywhere whitespace-normal text-muted-foreground"
						title={handles}
					>
						{handles}
					</div>
				)}
				{row.own && row.linkAccount !== undefined && (
					<InlineLink
						size="xs"
						tone="muted"
						className="block whitespace-normal"
						render={<Link {...settingsLink("account", "connected-accounts")} />}
					>
						Link your {row.linkAccount} account
					</InlineLink>
				)}
			</div>
		</div>
	);
}

function PersonWork({ person }: { person: Person }) {
	const tools = use(Tools);
	return (
		<div className="space-y-5">
			<div className="flex flex-wrap gap-3 text-sm text-muted-foreground">
				{person.accounts.map((account) => (
					<span key={refKey(account)}>
						{account.origin.name} {account.nativeLabel}
					</span>
				))}
			</div>
			{person.cells.map((cell) => (
				<section key={cell.provider + cell.kind}>
					<h3 className="mb-2 font-medium">
						{tools.find((tool) => tool.provider === cell.provider)?.name} ·{" "}
						{
							tools
								.find((tool) => tool.provider === cell.provider)
								?.activityMeasures?.find((m) => m.kind === cell.kind)?.label
						}
					</h3>
					<ul className="divide-y">
						{cell.items.map((item, index) => (
							<li className="py-2" key={index}>
								<WorkTitle item={item} />
							</li>
						))}
					</ul>
				</section>
			))}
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
	items,
	title,
	measure,
	tool,
}: {
	items: ProviderReference[];
	title: string;
	measure: ActivityMeasure;
	tool: LibraryAdapter;
}) {
	const amount = formatNumber(items.length);
	return (
		<Popover presentation="auto">
			<PopoverTrigger
				render={<Button variant="ghost" size="xs" />}
				aria-label={`${title}, ${amount}`}
				title={measure.label}
			>
				<CountIcon measure={measure} tool={tool} />
				{amount}
			</PopoverTrigger>
			<PopoverContent className="w-96">
				<div className="flex items-center gap-2">
					<PopoverTitle className="flex-1">{title}</PopoverTitle>
					<CopyButton
						aria-label="Copy items"
						value={items
							.map((item) =>
								[refText(item, "named"), isAvailableReference(item) && item.url]
									.filter(Boolean)
									.join(" "),
							)
							.join("\n")}
					/>
					<PopoverClose render={<Button variant="ghost" size="icon-sm" aria-label="Close" />}>
						<XIcon aria-hidden />
					</PopoverClose>
				</div>
				<ItemScope items={items}>
					<ul className="max-h-[50dvh] divide-y overflow-y-auto">
						{items.map((item, index) => (
							<li className="py-2" key={index}>
								<WorkTitle item={item} />
							</li>
						))}
					</ul>
				</ItemScope>
			</PopoverContent>
		</Popover>
	);
}

function CurrentItem({ item }: { item: Person["current"][number] }) {
	const now = useNow();
	return (
		<div>
			<WorkTitle item={item.reference} />
			{item.waitingSince && (
				<div className="ps-5 text-xs text-muted-foreground">
					<time dateTime={item.waitingSince.toISOString()} title={formatDate(item.waitingSince)}>
						Waiting for review for {formatDistance(item.waitingSince, now)}
					</time>
				</div>
			)}
		</div>
	);
}
function CurrentWork({ items }: { items: Person["current"] }) {
	if (items.length === 0) {
		return null;
	}
	return (
		<div className="grid gap-1 whitespace-normal @min-6xl/people:min-w-48">
			{items.slice(0, 3).map((item) => (
				<CurrentItem key={refKey(item.reference)} item={item} />
			))}
			{items.length > 3 && (
				<Collapsible>
					<CollapsibleSummary>{formatNumber(items.length - 3)} more</CollapsibleSummary>
					<CollapsibleContent>
						{items.slice(3).map((item) => (
							<CurrentItem key={refKey(item.reference)} item={item} />
						))}
					</CollapsibleContent>
				</Collapsible>
			)}
		</div>
	);
}

function Weeks({ row, starts }: { row: Person; starts: Date[] }) {
	return (
		<div className="flex items-center justify-center">
			{starts.map((start) => {
				const events = row.events.filter(
					(event) =>
						event.occurredAt >= start &&
						event.occurredAt.getTime() < start.getTime() + millisecondsInWeek,
				);
				const latest = events[0];
				if (!latest) {
					return (
						<span key={start.getTime()} aria-hidden className="flex w-6 justify-center">
							<span className="size-1 rounded-full bg-border" />
						</span>
					);
				}
				return (
					<Tooltip key={start.getTime()} toggleable delay={200}>
						<TooltipTrigger
							render={<Button variant="ghost" size="icon-xs" />}
							aria-label={`${row.name}, week of ${formatUtcShortDay(start)}`}
						>
							<EventMark event={latest} />
						</TooltipTrigger>
						<TooltipContent>
							<span className="block font-medium">Week of {formatUtcShortDay(start)}</span>
							{events.map((event, index) => (
								<span className="block" key={index}>
									<EventMark event={event} textOnly /> · {refText(event.reference, "named")}
								</span>
							))}
						</TooltipContent>
					</Tooltip>
				);
			})}
		</div>
	);
}

function workColumns(tools: LibraryAdapter[]) {
	return tools.flatMap((tool) => {
		const measures = tool.activityMeasures ?? [];
		if (tools.length === 1) {
			return measures.map((measure) => ({ tool, label: measure.label, measures: [measure] }));
		}
		return [{ tool, label: tool.openIn?.(measures[0]?.kind ?? "") ?? tool.name, measures }];
	});
}

function LastWork({ event }: { event: WorkEvent }) {
	const place = use(ShowPlaces) ? placeName(event.reference) : undefined;
	return (
		<div className="whitespace-normal @min-6xl/people:min-w-44">
			<WorkTitle item={event.reference} includePlace={false} />
			<div className="ps-5 text-xs text-muted-foreground">
				<EventMark event={event} textOnly /> · <RelativeTime value={event.occurredAt} />
				{place !== undefined && <> · {place}</>}
			</div>
		</div>
	);
}
function PeopleGrid({
	range,
	compact,
	rows,
	starts,
	label,
	columns,
	repeated,
	waiting,
	onPerson,
}: {
	range: ActivityRange;
	compact: boolean;
	rows: Person[];
	starts: Date[];
	label: string;
	columns: ReturnType<typeof workColumns>;
	repeated: Set<string>;
	waiting: boolean;
	onPerson: (row: Person) => void;
}) {
	const multi = use(Tools).length > 1;
	const grouped = compact && multi;
	return (
		<Table
			bordered
			aria-label={label}
			containerClassName="@container/people scroll-ps-48"
			className="@max-6xl/people:block"
		>
			<TableHeader className="@max-6xl/people:sr-only">
				<TableRow variant="static">
					<TableHead pinned>{label === "Automation" ? "Account" : "Person"}</TableHead>
					<TableHead>Now</TableHead>
					<TableHead>Last</TableHead>

					{grouped ? (
						<TableHead>Activity</TableHead>
					) : (
						columns.map((column) => (
							<TableHead key={column.label} className="text-center">
								<span className="inline-flex items-center gap-1.5">
									{multi && <column.tool.mark aria-hidden size={14} />}
									{column.label}
								</span>
							</TableHead>
						))
					)}
					<TableHead className="text-center">Weeks</TableHead>
				</TableRow>
			</TableHeader>
			<TableBody className="@max-6xl/people:block">
				{rows.map((row) => {
					const { lastWork } = row;
					const current = waiting ? row.current.filter((item) => item.waitingSince) : row.current;
					const counts = columns.map(({ tool, label: heading, measures }) => {
						const cells = measures.flatMap((measure) => {
							const cell = row.cells.find(
								(candidate) =>
									candidate.provider === tool.provider && candidate.kind === measure.kind,
							);
							return cell && cell.items.length > 0 ? [{ cell, measure }] : [];
						});
						const content = cells.length > 0 && (
							<span key={heading} className="inline-flex items-center">
								<span className={grouped ? "me-1" : "ms-2 hidden @max-6xl/people:inline-flex"}>
									{multi && <tool.mark aria-hidden size={14} />}
								</span>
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
						if (grouped) {
							return content;
						}
						return (
							<TableCell
								key={heading}
								data-empty={cells.length === 0 ? "" : undefined}
								className="py-1 text-center tabular-nums @max-6xl/people:block @max-6xl/people:p-0 @max-6xl/people:data-empty:hidden"
							>
								{content}
							</TableCell>
						);
					});
					return (
						<TableRow
							className="@max-6xl/people:flex @max-6xl/people:flex-wrap @max-6xl/people:items-center"
							key={row.key}
							variant={row.own ? "highlighted" : "default"}
						>
							<TableCell
								pinned
								className="py-1 @max-6xl/people:static @max-6xl/people:block @max-6xl/people:w-full @max-6xl/people:bg-transparent @max-6xl/people:pt-3 @max-6xl/people:after:hidden"
							>
								<Identity
									row={row}
									repeated={repeated.has(row.name)}
									onSelect={() => onPerson(row)}
								/>
							</TableCell>
							<TableCell
								data-empty={current.length === 0 ? "" : undefined}
								className="py-2 @max-6xl/people:block @max-6xl/people:w-full @max-6xl/people:data-empty:hidden"
							>
								<CurrentWork items={current} />
							</TableCell>
							<TableCell className="py-1 @max-6xl/people:block @max-6xl/people:w-full">
								{lastWork && <LastWork event={lastWork} />}
								{!lastWork && row.events.length === 0 && row.cells.length === 0 && (
									<span className="text-xs whitespace-normal text-muted-foreground">
										No activity in {ACTIVITY_RANGE_DEFS[range].inSentence}
									</span>
								)}
							</TableCell>
							{grouped ? (
								<TableCell className="py-1 @max-6xl/people:block">
									<div className="flex flex-wrap items-center gap-x-3">{counts}</div>
								</TableCell>
							) : (
								counts
							)}
							<TableCell className="@max-6xl/people:ms-auto @max-6xl/people:block @max-6xl/people:py-2">
								<Weeks row={row} starts={starts} />
							</TableCell>
						</TableRow>
					);
				})}
			</TableBody>
		</Table>
	);
}

interface WorkEntry {
	latest: WorkEvent & { name: string };
	participants: string[];
	waitingSince?: Date;
	related: { label: string; reference: VisibleReference; participants: string[] }[];
}

function ItemRows({ items }: { items: WorkEntry[] }) {
	const tools = use(Tools);
	return (
		<ol className="divide-y border-y" aria-label="Work items">
			{items.map(({ latest, participants, related, waitingSince }) => {
				const tool = tools.find((candidate) => candidate.provider === latest.provider);
				return (
					<li key={refKey(latest.reference)} className="space-y-2 py-3 text-sm">
						<div className="flex flex-wrap items-start gap-x-4 gap-y-1">
							<div className="min-w-0 flex-1 basis-64">
								<CurrentItem item={{ reference: latest.reference, waitingSince }} />
							</div>
							<div className="flex flex-wrap items-center gap-2 text-xs">
								{tool && <tool.mark size={14} aria-label={tool.name} />}
								{latest.name}
								<EventMark event={latest} showLabel />
								<span className="text-muted-foreground">
									<RelativeTime value={latest.occurredAt} />
								</span>
							</div>
						</div>
						{participants.length > 1 && (
							<div className="text-xs text-muted-foreground">
								With {participants.filter((name) => name !== latest.name).join(", ")}
							</div>
						)}
						{related.length > 0 && (
							<ul className="ms-2 space-y-2 border-s ps-3">
								{related.map(({ reference, label, participants: names }) => (
									<li
										key={refKey(reference)}
										className="flex flex-wrap items-baseline gap-x-3 gap-y-1"
									>
										<span className="text-xs text-muted-foreground">{label}</span>
										<WorkTitle item={reference} />
										<span className="text-xs text-muted-foreground">{names.join(", ")}</span>
									</li>
								))}
							</ul>
						)}
					</li>
				);
			})}
		</ol>
	);
}

function ToolTrends({ data, starts }: { data: WorkspacePeople; starts: Date[] }) {
	return (
		<Table bordered aria-label="Weekly activity">
			<TableHeader>
				<TableRow variant="static">
					<TableHead pinned className="w-40">
						Week of
					</TableHead>
					{starts.map((start) => (
						<TableHead className="text-center" key={start.getTime()}>
							{formatUtcShortDay(start)}
						</TableHead>
					))}
				</TableRow>
			</TableHeader>
			{data.tools.map((tool) => {
				const measures = tool.activityMeasures ?? [];
				const name = tool.openIn?.(measures[0]?.kind ?? "") ?? tool.name;
				return (
					<TableBody key={tool.provider} aria-label={name}>
						<TableRow variant="static">
							<TableHead pinned>
								<span className="inline-flex items-center gap-2">
									<tool.mark aria-hidden size={16} />
									{name}
								</span>
							</TableHead>
							<TableCell colSpan={starts.length} />
						</TableRow>
						{measures.map((measure) => (
							<TableRow key={measure.kind}>
								<TableCell pinned>{measure.label}</TableCell>
								{starts.map((start) => {
									const items =
										data.weeks.find(
											(week) =>
												week.start.getTime() === start.getTime() &&
												week.kind === measure.kind &&
												week.provider === tool.provider,
										)?.items ?? [];
									return (
										<TableCell key={start.getTime()} className="text-center tabular-nums">
											{items.length > 0 ? (
												<WorkCount
													measure={measure}
													tool={tool}
													items={items}
													title={`${name} · ${measure.label} · Week of ${formatUtcShortDay(start)}`}
												/>
											) : (
												<span className="text-muted-foreground">0</span>
											)}
										</TableCell>
									);
								})}
							</TableRow>
						))}
					</TableBody>
				);
			})}
		</Table>
	);
}
/** Each row comes from the workspace read. A name or handle is never proof of a shared account. */
export function WorkspacePeopleTable({
	data,
	compact = true,
	view = "people",
	onViewChange,
}: {
	data: WorkspacePeople;
	compact?: boolean;
	view?: WorkspaceActivityView;
	onViewChange?: (view: WorkspaceActivityView) => void;
}) {
	const [search, setSearch] = useState("");
	const [waiting, setWaiting] = useState(false);
	const [itemSearch, setItemSearch] = useState("");
	const itemsView = view === "timeline";
	const query = (itemsView ? itemSearch : search).trim().toLowerCase();
	const rows = data.people.filter(
		(row) =>
			(!waiting || row.current.some((item) => item.waitingSince)) &&
			[row.name, ...row.accounts.flatMap((account) => [account.nativeLabel, account.title])].some(
				(name) => name?.toLowerCase().includes(query) === true,
			),
	);
	const items = data.items.filter(
		(entry) =>
			(!waiting || entry.waitingSince !== undefined) &&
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
	const [person, setPerson] = useState<Person>();
	const [selected, setItem] = useState<VisibleReference>();
	const group =
		selected &&
		data.connected.find((set) => set.items.some((other) => refKey(selected) === refKey(other)));
	const grid = {
		range: data.range,
		compact,
		onPerson: setPerson,
		starts,
		columns,
		repeated: ambiguousKeys(all.map((row) => row.name)),
		waiting,
	};
	return (
		<Tools value={data.tools}>
			<ShowPlaces value={data.showPlaces}>
				<OpenItem value={setItem}>
					<Tabs<WorkspaceActivityView>
						value={view}
						onValueChange={(next) => {
							if (next !== null) {
								onViewChange?.(next);
							}
						}}
					>
						<ActivityTabs />
						<TabsContent value="trends">
							<ToolTrends data={data} starts={starts} />
						</TabsContent>
						{view !== "trends" && (
							<TabsContent value={view}>
								<div className="space-y-4">
									{data.latest.length > 0 && (
										<section className="space-y-2">
											<h2 className="font-medium">
												{data.since ? "Since you last looked" : "Latest"}
											</h2>
											<ul className="divide-y border-y">
												{data.latest.slice(0, 3).map((item) => (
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
										</section>
									)}
									<div className="flex flex-wrap items-center gap-2">
										<span className="me-auto text-sm font-medium" role="status">
											{(query !== "" || waiting) && `${formatNumber(shown)} of `}
											{formatNumber(total)} {total === 1 ? noun[0] : noun[1]}
										</span>
										<span className="text-xs text-muted-foreground">Latest activity first</span>
										{data.people.some((row) => row.current.some((item) => item.waitingSince)) && (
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
											<ItemRows items={items} />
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
					<Drawer
						swipeDirection="right"
						open={person !== undefined || selected !== undefined}
						onOpenChange={(open) => {
							if (!open) {
								setItem(undefined);
								setPerson(undefined);
							}
						}}
					>
						<DrawerContent size="detail">
							<DrawerHeader>
								<div className="flex items-center justify-between gap-2">
									<DrawerTitle>{selected ? "Work" : person?.name}</DrawerTitle>
									<DrawerClose
										render={<Button variant="ghost" size="icon-sm" aria-label="Close" />}
									>
										<XIcon aria-hidden />
									</DrawerClose>
								</div>
							</DrawerHeader>
							<DrawerBody>
								{selected && person && (
									<Button variant="ghost" size="sm" onClick={() => setItem(undefined)}>
										Back to {person.name}
									</Button>
								)}
								{selected && (
									<WorkItemDetails
										frame="panel"
										state={{
											status: "ready",
											reference: selected,
											asOf: data.to,
											content: group && (
												<section>
													<h3 className="font-medium">People involved</h3>
													<p className="mt-1 text-sm">{group.participants.join(", ")}</p>
												</section>
											),
											links:
												group?.items
													.filter((other) => refKey(other) !== refKey(selected))
													.map((reference) => ({
														reference,
														label: "Related",
														link: (
															<InlineLink className="w-full" onClick={() => setItem(reference)} />
														),
													})) ?? [],
										}}
									/>
								)}
								{!selected && person && <PersonWork person={person} />}
							</DrawerBody>
						</DrawerContent>
					</Drawer>
				</OpenItem>
			</ShowPlaces>
		</Tools>
	);
}
