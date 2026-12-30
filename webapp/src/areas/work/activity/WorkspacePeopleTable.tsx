import { Link } from "@tanstack/react-router";
import { HistoryIcon, XIcon } from "lucide-react";
import { createContext, use, useState } from "react";
import type { ProviderReference, VisibleReference } from "@/api/types.gen";
import { WorkItemDetails } from "@/areas/work/items/WorkItemDetails";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { PersonAvatar } from "@/components/ui/avatar";
import { Button } from "@/components/ui/button";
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
import { Toggle } from "@/components/ui/toggle";
import { ItemReference, ItemScope } from "@/integrations/items/ItemReference";
import { refKey, refText } from "@/integrations/items/ladder";
import { byProvider, useWorkGlyph } from "@/integrations/registry";
import { settingsLink } from "@/lib/commands/settings-pages";
import { formatDate } from "@/lib/dates";
import { ITEM_KIND, itemKindNoun } from "@/lib/item-kinds";
import { isAvailableReference } from "@/lib/item-reference";
import { formatNumber } from "@/lib/numbers";
import { capitalise } from "@/lib/text";
import { NoneMark } from "./ActionChip";
import { useActivityGrammar } from "./activity-grammar";
import { ACTIVITY_KINDS } from "./activity-kind-defs";
import { ambiguousKeys } from "./activity-options";
import { weekStarts } from "./activity-tally";

import { activityEvent } from "./timeline-events";

interface WeekEvent {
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
	lastWork: WeekEvent & { reference?: ProviderReference };
	current: { reference: VisibleReference; waitingSince?: Date }[];
	cells: { provider: string; kind: string; items: ProviderReference[] }[];
	weeks: (WeekEvent & { start: Date })[];
}
export interface WorkspacePeople {
	from: Date;
	to: Date;
	latest: (WeekEvent & { reference: VisibleReference; name: string })[];
	since?: Date;
	connected: { items: VisibleReference[]; participants: string[] }[];
	people: Person[];
	automation: Person[];
}

const OpenItem = createContext<((item: VisibleReference) => void) | undefined>(undefined);
function WorkTitle({ item }: { item: ProviderReference }) {
	const open = use(OpenItem);
	if (!open || !isAvailableReference(item)) {
		return <ItemReference to={item} level="named" />;
	}
	return (
		<InlineLink onClick={() => open(item)}>
			<ItemReference to={item} level="named" interactive={false} quiet />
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
	const Mark =
		accounts.length === 1 && accounts[0]
			? byProvider.get(accounts[0].origin.provider)?.mark
			: undefined;
	const handles = accounts.map((account) => account.nativeLabel).join(" · ");
	return (
		<div className="flex w-32 items-center gap-2 sm:w-44">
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
						{byProvider.get(cell.provider)?.name} · {cellName(cell)}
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

function EventMark({ event, showLabel = false }: { event: WeekEvent; showLabel?: boolean }) {
	const grammar = useActivityGrammar(event.provider);
	const code = ACTIVITY_KINDS.find((candidate) => candidate === event.kind);
	const action = code
		? activityEvent(code, event.occurredAt, undefined, grammar)
		: grammar.artwork?.activity?.(event.kind);
	const Icon = action?.icon ?? HistoryIcon;
	const label = [formatDate(event.occurredAt), grammar.adapter?.name, action?.label ?? "Activity"]
		.filter(Boolean)
		.join(" · ");
	return (
		<span className="inline-flex items-center gap-1.5" title={label} role="img" aria-label={label}>
			<Icon aria-hidden className={action && "ink" in action ? action.ink : undefined} size={15} />
			{showLabel && (action?.label ?? "Activity")}
		</span>
	);
}

function CountIcon({ kind, provider }: { kind: string; provider: string }) {
	const Icon = useWorkGlyph(kind, provider);
	return <Icon aria-hidden size={15} />;
}

function WorkCount({
	items,
	title,
	cell,
	more = false,
	distinguish = false,
}: {
	items: ProviderReference[];
	title: string;
	cell?: Person["cells"][number];
	more?: boolean;
	distinguish?: boolean;
}) {
	if (items.length === 0) {
		return <NoneMark />;
	}
	const amount = formatNumber(items.length);
	const Mark = distinguish && cell ? byProvider.get(cell.provider)?.mark : undefined;
	return (
		<Popover presentation="auto">
			<PopoverTrigger
				render={<Button variant="ghost" size="xs" />}
				aria-label={`${title}, ${amount}`}
			>
				{Mark && <Mark size={14} aria-hidden />}
				{cell && <CountIcon {...cell} />}
				{more && "+"}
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

const categories = [
	{ label: "Code", kinds: [ITEM_KIND.pullRequest] },
	{ label: "Reviews", kinds: [ITEM_KIND.pullRequestReview] },
	{ label: "Issues", kinds: [ITEM_KIND.issue] },
	{ label: "Writing and talk", kinds: [ITEM_KIND.document, ITEM_KIND.thread, ITEM_KIND.board] },
];

function cellName({ provider, kind }: Person["cells"][number]) {
	return capitalise(byProvider.get(provider)?.nouns?.get(kind)?.many ?? itemKindNoun(kind, 2));
}

function PeopleGrid({
	rows,
	starts,
	label,
	columns,
	repeated,
	waiting,
	onPerson,
}: {
	rows: Person[];
	starts: Date[];
	label: string;
	columns: { label: string; kinds: string[] }[];
	repeated: Set<string>;
	waiting: boolean;
	onPerson: (row: Person) => void;
}) {
	return (
		<Table bordered aria-label={label} containerClassName="scroll-ps-40 sm:scroll-ps-52">
			<TableHeader>
				<TableRow variant="static">
					<TableHead pinned>Person</TableHead>
					<TableHead>Working on now</TableHead>
					<TableHead>Last</TableHead>
					<TableHead className="text-center">Weeks</TableHead>
					{columns.map((column) => (
						<TableHead key={column.label} className="text-center">
							{column.label}
						</TableHead>
					))}
				</TableRow>
			</TableHeader>
			<TableBody>
				{rows.map((row) => {
					const { lastWork } = row;
					const current = waiting ? row.current.filter((item) => item.waitingSince) : row.current;
					const weeks = new Map(row.weeks.map((event) => [event.start.getTime(), event]));
					return (
						<TableRow key={row.key} variant={row.own ? "highlighted" : "default"}>
							<TableCell pinned className="py-1">
								<Identity
									row={row}
									repeated={repeated.has(row.name)}
									onSelect={() => onPerson(row)}
								/>
							</TableCell>
							<TableCell className="py-2">
								<div className="grid w-48 gap-1 whitespace-normal sm:w-64">
									{current.length === 0 && <NoneMark />}
									{current.slice(0, 3).map(({ reference, waitingSince }) => (
										<div key={refKey(reference)}>
											<WorkTitle item={reference} />
											{waitingSince && (
												<div className="ps-5 text-xs text-muted-foreground">
													Waiting for review since {formatDate(waitingSince)}
												</div>
											)}
										</div>
									))}
									{current.length > 3 && (
										<div>
											<WorkCount
												more
												title={`${row.name} · More open work`}
												items={current.slice(3).map((item) => item.reference)}
											/>
										</div>
									)}
								</div>
							</TableCell>
							<TableCell className="py-1">
								<div className="grid gap-0.5 text-xs">
									<EventMark event={lastWork} showLabel />
									<span className="ps-5 text-muted-foreground">
										<RelativeTime value={lastWork.occurredAt} />
									</span>
								</div>
							</TableCell>
							<TableCell>
								<div className="flex justify-center">
									{starts.map((start) => {
										const event = weeks.get(start.getTime());
										return (
											<span key={start.getTime()} className="flex w-5 items-center justify-center">
												{event ? (
													<EventMark event={event} />
												) : (
													<span aria-hidden className="size-1 rounded-full bg-border" />
												)}
											</span>
										);
									})}
								</div>
							</TableCell>
							{columns.map((column) => {
								const cells = row.cells.filter(
									(cell) => column.kinds.includes(cell.kind) && cell.items.length > 0,
								);
								return (
									<TableCell key={column.label} className="py-1 text-center tabular-nums">
										{cells.length === 0 ? (
											<NoneMark />
										) : (
											cells.map((cell) => (
												<WorkCount
													key={cell.provider + cell.kind}
													cell={cell}
													distinguish={cells.length > 1}
													items={cell.items}
													title={`${row.name} · ${byProvider.get(cell.provider)?.name ?? cell.provider} · ${cellName(cell)}`}
												/>
											))
										)}
									</TableCell>
								);
							})}
						</TableRow>
					);
				})}
			</TableBody>
		</Table>
	);
}

/** Each row comes from the workspace read. A name or handle is never proof of a shared account. */
export function WorkspacePeopleTable({ data }: { data: WorkspacePeople }) {
	const [search, setSearch] = useState("");
	const [waiting, setWaiting] = useState(false);
	const query = search.trim().toLowerCase();
	const rows = data.people.filter(
		(row) =>
			(!waiting || row.current.some((item) => item.waitingSince)) &&
			[row.name, ...row.accounts.flatMap((account) => [account.nativeLabel, account.title])].some(
				(name) => name?.toLowerCase().includes(query) === true,
			),
	);
	const starts = weekStarts(data.from, data.to);
	const all = [...data.people, ...data.automation];
	const cells = all.flatMap((row) => row.cells).filter((cell) => cell.items.length > 0);
	const columns = categories.flatMap(({ label, kinds }) => {
		const relevant = cells.filter((cell) => kinds.some((kind) => kind === cell.kind));
		const first = relevant[0];
		if (!first) {
			return [];
		}
		const same = relevant.every(
			(cell) => cell.provider === first.provider && cell.kind === first.kind,
		);
		return [{ label: same ? cellName(first) : label, kinds }];
	});
	const [person, setPerson] = useState<Person>();
	const [selected, setItem] = useState<VisibleReference>();
	const group =
		selected &&
		data.connected.find((set) => set.items.some((other) => refKey(selected) === refKey(other)));
	const grid = {
		onPerson: setPerson,
		starts,
		columns,
		repeated: ambiguousKeys(all.map((row) => row.name)),
		waiting,
	};
	return (
		<OpenItem value={setItem}>
			<div className="space-y-4">
				{data.latest.length > 0 && (
					<section className="space-y-2">
						<h2 className="font-medium">{data.since ? "Since you last looked" : "Latest"}</h2>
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
						{(query !== "" || waiting) && `${formatNumber(rows.length)} of `}
						{formatNumber(data.people.length)} {data.people.length === 1 ? "person" : "people"}
					</span>
					{data.people.some((row) => row.current.some((item) => item.waitingSince)) && (
						<Toggle variant="outline" size="sm" pressed={waiting} onPressedChange={setWaiting}>
							Waiting for a review
						</Toggle>
					)}
					<SearchInput
						className="w-full sm:w-64"
						placeholder="Search people"
						aria-label="Search people"
						value={search}
						onChange={(event) => setSearch(event.target.value)}
					/>
				</div>
				{rows.length > 0 ? (
					<PeopleGrid {...grid} rows={rows} label="People" />
				) : (
					<p className="text-sm text-muted-foreground">
						{query ? "No people match your search." : "No activity from people in this range."}
					</p>
				)}
				{!waiting && data.automation.length > 0 && (
					<section className="space-y-3 pt-4">
						<h2 className="font-medium">Automation</h2>
						<PeopleGrid {...grid} rows={data.automation} label="Automation" />
					</section>
				)}
			</div>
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
							<DrawerClose render={<Button variant="ghost" size="icon-sm" aria-label="Close" />}>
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
												link: <InlineLink className="w-full" onClick={() => setItem(reference)} />,
											})) ?? [],
								}}
							/>
						)}
						{!selected && person && <PersonWork person={person} />}
					</DrawerBody>
				</DrawerContent>
			</Drawer>
		</OpenItem>
	);
}
