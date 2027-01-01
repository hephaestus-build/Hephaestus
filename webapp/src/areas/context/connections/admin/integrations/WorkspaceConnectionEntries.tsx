import {
	ArchiveIcon,
	CircleCheckIcon,
	CircleDashedIcon,
	CirclePauseIcon,
	CircleXIcon,
	DownloadIcon,
	SearchXIcon,
} from "lucide-react";
import { type ReactElement, type ReactNode, useState } from "react";

import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Section } from "@/components/patterns/page/Section";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor, type StatusDefs } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import {
	AlertDialog,
	AlertDialogAction,
	AlertDialogCancel,
	AlertDialogContent,
	AlertDialogDescription,
	AlertDialogFooter,
	AlertDialogHeader,
	AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import { Field, FieldContent, FieldLabel } from "@/components/ui/field";
import { InlineLink, OutboundMark } from "@/components/ui/inline-link";
import { SearchInput } from "@/components/ui/input-group";
import { Item, ItemActions, ItemContent, ItemDescription, ItemTitle } from "@/components/ui/item";
import { Progress } from "@/components/ui/progress";
import { ScrollArea } from "@/components/ui/scroll-area";
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";
import { formatDate } from "@/lib/dates";
import { capitalise } from "@/lib/text";
import type { RetainedReadState } from "@/runtime/tanstack-query/retained-read";

/** The search shows from this many entries on. A shorter list is read at a glance. */
const SEARCH_FROM = 8;

const ENTRY_STATE_DEFS = {
	waiting: {
		label: "Waiting",
		icon: CircleDashedIcon,
		badgeVariant: "outline",
		description: "Sync hasn’t started.",
	},
	importing: {
		label: "Importing",
		icon: DownloadIcon,
		badgeVariant: "secondary",
		description: "Hephaestus is importing existing work.",
	},
	reading: {
		label: "Active",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description: "Hephaestus syncs changes.",
	},
	paused: {
		label: "Paused",
		icon: CirclePauseIcon,
		badgeVariant: "outline",
		description: "Sync is paused. Previously synced work is still available.",
	},
	failed: {
		label: "Failed",
		icon: CircleXIcon,
		badgeVariant: "destructive",
		description: "The last sync failed.",
	},
	archived: {
		label: "Archived",
		icon: ArchiveIcon,
		badgeVariant: "outline",
		description: "Archived in {tool}.",
	},
	not_found: {
		label: "Not found",
		icon: SearchXIcon,
		badgeVariant: "warning",
		description: "Hephaestus can’t find this {kind}.",
	},
} satisfies StatusDefs<string>;

/** The description of a state can name the tool and its noun. */
function stateDef(state: string, tool: string, kind: string) {
	const def = definitionFor(ENTRY_STATE_DEFS, state);
	return { ...def, description: def.description.replace("{tool}", tool).replace("{kind}", kind) };
}

/** One repository, project, channel, collection or file that a connection includes. */
export interface ConnectionEntry {
	/** The tool's own id. It stays when the entry is renamed. */
	nativeId: string;
	name: string;
	path?: string;
	url?: string;
	state?: string;
	/** One sentence from the server, for a entry that waits, failed or is gone. */
	reason?: string;
	/** A second fact about the entry, beside what its state says. */
	note?: { text: string; destructive?: boolean };
	updatedAt?: Date;
	/** The date of the oldest issue or pull request that is stored. Absent where the server does not know it. */
	historySince?: Date;
	/** Percent of the older work, while it is imported. */
	progress?: number;
	can: readonly string[];
}

/** What the server says before a entry is removed. */
export interface EntryEnding {
	/** The kinds of work that go, in the tool's own words: "pull requests", "issues". */
	removes: readonly string[];
	keeps: readonly string[];
	/** How to get the work back, in the tool's own words. Absent where the tool has none. */
	undo?: string;
}

type EndingState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| ({ status: "ready" } & EntryEnding);

export interface WorkspaceConnectionEntriesProps {
	/** The tool's own noun: repository, project, channel, collection, file. */
	noun: { one: string; many: string };
	/** The tool's name. */
	tool: string;
	state: RetainedReadState;
	entries: readonly ConnectionEntry[];
	/** A problem of the connection stops the sync, so no entry says that it syncs. */
	syncStopped?: boolean;
	/** A tool that chooses the entries itself, with where to change the choice. */
	chosenInTool?: { manageUrl?: string };
	/** Present where an admin can change whether new entries are included. */
	newEntries?: {
		included: boolean;
		pending: boolean;
		onChange: (included: boolean) => void;
		/** Present where including new entries widens what the workspace reads, so it asks first. */
		confirm?: { title: string; description: string; action: string };
	};
	/** The control that opens the choice of more entries. */
	add?: ReactElement;
	/** The entry whose pause, resume or removal is in flight. */
	pendingId?: string;
	onPause?: (entry: ConnectionEntry) => void;
	onResume?: (entry: ConnectionEntry) => void;
	/** Opens the step that starts an entry which waits for it. */
	onActivate?: (entry: ConnectionEntry) => void;
	/** Present where an entry has a history of its changes. */
	onViewHistory?: (entry: ConnectionEntry) => void;
	/** Lets this connection, and no other that reads the entry, write the reviews of its work. */
	onAct?: (entry: ConnectionEntry) => void;
	/** The entry that the removal dialog is open for, and what the server says about its removal. */
	ending?: { nativeId: string; state: EndingState };
	onEndingChange: (entry: ConnectionEntry | undefined) => void;
	onEnd: (entry: ConnectionEntry) => void;
}

const ENTRY_ACTIONS = ["activate", "pause", "resume", "act", "end"];

/** An entry without a state has its name and the tool's own id, and the id tells it from the others. */
function labelOf({ name, path, state, nativeId }: ConnectionEntry) {
	const label = path ?? name;
	return state === undefined ? `${label} ${nativeId}` : label;
}

function EntryRow({
	entry,
	tool,
	kind,
	syncStopped,
	pending,
	onPause,
	onResume,
	onActivate,
	onViewHistory,
	onAct,
	onRemove,
}: {
	entry: ConnectionEntry;
	tool: string;
	kind: string;
	syncStopped: boolean;
	pending: boolean;
	onPause: () => void;
	onResume: () => void;
	onActivate: () => void;
	onViewHistory?: () => void;
	onAct: () => void;
	onRemove: () => void;
}) {
	const { url, state, reason, note, updatedAt, progress, historySince, can } = entry;
	const label = labelOf(entry);
	const of = <span className="sr-only">{label}</span>;
	const synced = state === "importing" ? undefined : updatedAt;
	// "Active" promises a sync. The notice of the connection says why none runs.
	const claimsSync = state === "reading" && syncStopped;
	// One action has room beside the record on a phone. Two take the room of its text.
	const actions =
		ENTRY_ACTIONS.filter((action) => can.includes(action)).length +
		(onViewHistory === undefined ? 0 : 1);
	return (
		<Item size="sm" role="listitem">
			<ItemContent measure={actions > 1 ? "sentence" : "name"}>
				<ItemTitle>
					{url === undefined ? label : <InlineLink href={url}>{label}</InlineLink>}
					{state !== undefined && !claimsSync && <StatusBadge def={stateDef(state, tool, kind)} />}
				</ItemTitle>
				{reason !== undefined && <ItemDescription>{reason}</ItemDescription>}
				{note !== undefined && (
					<ItemDescription className={note.destructive === true ? "text-destructive" : undefined}>
						{note.text}
					</ItemDescription>
				)}
				{state === "importing" && progress !== undefined && (
					<div className="flex items-center gap-2">
						<Progress value={progress} className="h-1 w-24" aria-label={`Import of ${label}`} />
						<span className="text-xs text-muted-foreground tabular-nums">{progress}%</span>
					</div>
				)}
				{(synced !== undefined || historySince !== undefined) && (
					<ItemDescription>
						{synced !== undefined && (
							<>
								Last synced <RelativeTime value={synced} />
							</>
						)}
						{synced !== undefined && historySince !== undefined && " · "}
						{historySince !== undefined && `History since ${formatDate(historySince)}`}
					</ItemDescription>
				)}
			</ItemContent>
			<ItemActions>
				{can.includes("activate") && (
					<Button variant="outline" size="sm" pending={pending} onClick={onActivate}>
						Activate… {of}
					</Button>
				)}
				{can.includes("pause") && (
					<Button variant="outline" size="sm" pending={pending} onClick={onPause}>
						Pause {of}
					</Button>
				)}
				{can.includes("resume") && (
					<Button variant="outline" size="sm" pending={pending} onClick={onResume}>
						Resume {of}
					</Button>
				)}
				{can.includes("act") && (
					<Button variant="outline" size="sm" pending={pending} onClick={onAct}>
						Review from this connection {of}
					</Button>
				)}
				{onViewHistory !== undefined && (
					<Button variant="ghost" size="sm" onClick={onViewHistory}>
						History {of}
					</Button>
				)}
				{can.includes("end") && (
					<Button variant="ghost" size="sm" disabled={pending} onClick={onRemove}>
						Remove… {of}
					</Button>
				)}
			</ItemActions>
		</Item>
	);
}

function EndingBody({ state }: { state: EndingState }) {
	if (state.status === "loading") {
		return <Skeleton className="h-16 w-full" />;
	}
	if (state.status === "error") {
		return <QueryErrorAlert title="Couldn’t load the list of data to delete" {...state} />;
	}
	return (
		<div className="flex flex-col gap-2 text-sm">
			{state.removes.length > 0 && (
				<>
					<p>Data to delete from Hephaestus</p>
					<ul className="list-disc ps-5">
						{state.removes.map((kind) => (
							<li key={kind}>{capitalise(kind)}</li>
						))}
					</ul>
				</>
			)}
			{state.keeps.map((sentence) => (
				<p key={sentence}>{sentence}</p>
			))}
			{state.undo !== undefined && <p>{state.undo}</p>}
		</div>
	);
}

/**
 * What one connection reads: its repositories, projects, channels or collections, each with its
 * state and the steps that the server allows for it now.
 */
export function WorkspaceConnectionEntries({
	noun,
	tool,
	state,
	entries,
	syncStopped = false,
	chosenInTool,
	newEntries,
	add,
	pendingId,
	onPause,
	onResume,
	onActivate,
	onViewHistory,
	onAct,
	ending,
	onEndingChange,
	onEnd,
}: WorkspaceConnectionEntriesProps) {
	const [query, setQuery] = useState("");
	const [confirming, setConfirming] = useState(false);
	// The question stands only while the server says that new entries are not included.
	if (confirming && newEntries?.included !== false) {
		setConfirming(false);
	}
	const widening = confirming ? newEntries : undefined;
	const needle = query.trim().toLowerCase();
	const shown =
		needle === ""
			? entries
			: entries.filter(({ name, path }) => (path ?? name).toLowerCase().includes(needle));
	const ended = ending && entries.find(({ nativeId }) => nativeId === ending.nativeId);
	const endingState = ended && ending.state;
	const removing = ended !== undefined && pendingId === ended.nativeId;

	const manageUrl = chosenInTool?.manageUrl;
	let list: ReactNode;
	if (state.status === "loading") {
		list = (
			<div className="flex flex-col gap-2">
				<Skeleton className="h-10 w-full" />
				<Skeleton className="h-10 w-full" />
				<Skeleton className="h-10 w-full" />
			</div>
		);
	} else if (state.status === "error") {
		list = <QueryErrorAlert title={`Couldn’t load the ${noun.many}`} {...state} />;
	} else if (entries.length === 0) {
		list = (
			<EmptyState
				title={`No ${noun.many} yet`}
				description={chosenInTool ? `Choose the ${noun.many} in ${tool}.` : undefined}
				action={
					manageUrl !== undefined && (
						<Button
							variant="outline"
							size="sm"
							render={<a href={manageUrl} target="_blank" rel="noopener noreferrer" />}
						>
							Choose in {tool}
							<OutboundMark />
						</Button>
					)
				}
			/>
		);
	} else {
		list = (
			<>
				{entries.length >= SEARCH_FROM && (
					<SearchInput
						aria-label={`Search ${noun.many}`}
						placeholder={`Search ${noun.many}`}
						value={query}
						onChange={(event) => setQuery(event.target.value)}
					/>
				)}
				{shown.length === 0 ? (
					<p className="text-sm text-muted-foreground" role="status">
						No matching {noun.many}
					</p>
				) : (
					<ScrollArea viewportClassName="max-h-96">
						<div role="list" className="divide-y border-t">
							{shown.map((entry) => (
								<EntryRow
									key={entry.nativeId}
									entry={entry}
									tool={tool}
									kind={noun.one}
									syncStopped={syncStopped}
									pending={pendingId === entry.nativeId}
									onPause={() => onPause?.(entry)}
									onResume={() => onResume?.(entry)}
									onActivate={() => onActivate?.(entry)}
									onViewHistory={onViewHistory && (() => onViewHistory(entry))}
									onAct={() => onAct?.(entry)}
									onRemove={() => onEndingChange(entry)}
								/>
							))}
						</div>
					</ScrollArea>
				)}
			</>
		);
	}

	const refreshFailure = state.status === "ready" ? state.refreshFailure : undefined;
	// The empty list offers the same way as its own next step.
	const manage =
		manageUrl === undefined || entries.length === 0 ? undefined : (
			<InlineLink href={manageUrl} external>
				Manage in {tool}
			</InlineLink>
		);
	return (
		<Section title={capitalise(noun.many)} actions={chosenInTool ? manage : add} level={3}>
			<div className="flex flex-col gap-4">
				{refreshFailure !== undefined && (
					<QueryErrorAlert title={`Couldn’t refresh ${noun.many}`} {...refreshFailure} />
				)}
				{newEntries !== undefined && state.status === "ready" && (
					<Field orientation="horizontal">
						<FieldContent>
							<FieldLabel>Include new {noun.many}</FieldLabel>
						</FieldContent>
						<Switch
							checked={newEntries.included}
							pending={newEntries.pending}
							onCheckedChange={(included, details) => {
								details.cancel();
								if (included && newEntries.confirm !== undefined) {
									setConfirming(true);
									return;
								}
								newEntries.onChange(included);
							}}
						/>
					</Field>
				)}
				{list}
			</div>
			<AlertDialog
				open={widening !== undefined}
				onOpenChange={(open) => {
					if (!open && widening?.pending !== true) {
						setConfirming(false);
					}
				}}
			>
				<AlertDialogContent>
					<AlertDialogHeader>
						<AlertDialogTitle>{newEntries?.confirm?.title}</AlertDialogTitle>
						<AlertDialogDescription>{newEntries?.confirm?.description}</AlertDialogDescription>
					</AlertDialogHeader>
					<AlertDialogFooter>
						<AlertDialogCancel disabled={widening?.pending}>Cancel</AlertDialogCancel>
						<AlertDialogAction
							pending={widening?.pending ?? false}
							onClick={() => widening?.onChange(true)}
						>
							{newEntries?.confirm?.action}
						</AlertDialogAction>
					</AlertDialogFooter>
				</AlertDialogContent>
			</AlertDialog>
			<AlertDialog
				open={ended !== undefined}
				onOpenChange={(open) => {
					if (!open && !removing) {
						onEndingChange(undefined);
					}
				}}
			>
				<AlertDialogContent>
					<AlertDialogHeader>
						<AlertDialogTitle>Remove {ended && labelOf(ended)}?</AlertDialogTitle>
						<AlertDialogDescription render={<div />}>
							{endingState && <EndingBody state={endingState} />}
						</AlertDialogDescription>
					</AlertDialogHeader>
					<AlertDialogFooter>
						<AlertDialogCancel disabled={removing}>Cancel</AlertDialogCancel>
						<AlertDialogAction
							variant="destructive"
							pending={removing}
							disabled={endingState?.status !== "ready"}
							onClick={() => ended && onEnd(ended)}
						>
							{removing ? "Removing…" : "Remove"}
						</AlertDialogAction>
					</AlertDialogFooter>
				</AlertDialogContent>
			</AlertDialog>
		</Section>
	);
}
