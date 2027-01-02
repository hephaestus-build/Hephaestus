import { LibraryIcon, PlusIcon, SearchXIcon } from "lucide-react";
import { type ReactElement, type ReactNode, useId, useState } from "react";
import type { LearningRef, LearningType, ManagedLearningEntry } from "@/api/types.gen";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertAction, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { SearchInput } from "@/components/ui/input-group";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { PanelState } from "@/lib/panel-state";
import { andList } from "@/lib/text";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

import { DeleteDraftQuestion } from "./DeleteDraftQuestion";
import { EntryLinksDialog, type ListChange } from "./EntryLinksDialog";
import { EntryMenu, type EntryMenuProps } from "./EntryMenu";
import { type NewLearningEntry, NewLearningEntryDialog } from "./NewLearningEntryDialog";
import { helpsWithNothing } from "./what-helps";

/** What the Manage list of each kind takes from its route. */
export interface ManageListPageProps {
	state: PanelState<{
		/** Every entry of the workspace, of each kind: a list also names what its entries help with. */
		entries: readonly ManagedLearningEntry[];
		/** Set when the latest read failed, so `entries` are the last known ones. */
		refreshFailure?: RefreshFailure;
	}>;
	/** The entries with a change on its way, by key. */
	pendingKeys: ReadonlySet<string>;
	/** A new entry is on its way. */
	creating: boolean;
	/** The route keeps it in the address. */
	search: string;
	onSearchChange: (search: string) => void;
	/** A link without content to the Manage page of an entry. */
	entryLink: (entry: LearningRef) => ReactElement;
	/** A link without content to the page that compares each new text of the catalog with ours. */
	releasesLink: ReactElement;
	/** A link without content to the catalog of the instance. */
	catalogLink: ReactElement;
	/**
	 * Answers whether the entry exists now. The route then opens its page, where the admin writes the
	 * text. A refused entry keeps the dialog open with what the admin typed.
	 */
	onCreate: (entry: NewLearningEntry) => Promise<boolean>;
	/** Answers whether the change is saved. */
	onSetHelpsWith: (entry: ManagedLearningEntry, change: ListChange) => Promise<boolean>;
	/** Runs at once. The host offers Undo. */
	onSetState: (entry: ManagedLearningEntry, state: "ACTIVE" | "ARCHIVED") => void;
	/** Runs after the admin said yes. */
	onDelete: (entry: ManagedLearningEntry) => void;
}

interface ManageListProps extends Omit<ManageListPageProps, "state"> {
	state: ManageListPageProps["state"];
	/** What the list holds, in the plural and in lower case: "activities". */
	what: string;
	/** The words on the button that starts a new one: "New activity". */
	newLabel: string;
	/** What an admin can create here. The first one is chosen first. */
	types: readonly [LearningType, ...LearningType[]];
	description: string;
	emptyDescription: string;
	/** The entries of this list, before the search. */
	own: readonly ManagedLearningEntry[];
	/** The search and the filter left nothing. */
	noMatch: boolean;
	onClear: () => void;
	filter?: ReactNode;
	children: (
		menu: (entry: ManagedLearningEntry, move?: EntryMenuProps["move"]) => ReactElement,
	) => ReactNode;
}

const SEARCH_ID = "learning-manage-search";
const LOADING_ROWS = [1, 2, 3, 4, 5];

/** One list of Learning > Manage: what an admin can start there, a search, and the entries in every state. */
export function ManageList({
	what,
	newLabel,
	types,
	description,
	emptyDescription,
	state,
	own,
	noMatch,
	search,
	onSearchChange,
	onClear,
	filter,
	pendingKeys,
	creating,
	entryLink,
	releasesLink,
	catalogLink,
	onCreate,
	onSetHelpsWith,
	onSetState,
	onDelete,
	children,
}: ManageListProps) {
	const headingId = useId();
	const clearRef = useFocusOnLeave(SEARCH_ID);
	const [newOpen, setNewOpen] = useState(false);
	// The key stays while the dialog closes, so the dialog does not empty under the reader.
	const [linking, setLinking] = useState<{ key: string; open: boolean } | null>(null);
	const [deleting, setDeleting] = useState<ManagedLearningEntry | null>(null);
	const entries = state.status === "ready" ? state.entries : [];
	const offered = own.filter((entry) => entry.releaseOffered);
	const newButton = (
		<Button disabled={state.status !== "ready"} onClick={() => setNewOpen(true)}>
			<PlusIcon />
			{newLabel}
		</Button>
	);
	return (
		<PageLayout>
			<PageHeader
				headingId={headingId}
				title="Learning"
				description={description}
				actions={
					<div className="flex flex-wrap gap-2">
						<Button variant="outline" render={catalogLink}>
							<LibraryIcon />
							Take from the catalog
						</Button>
						{newButton}
					</div>
				}
			/>
			{state.status === "loading" && (
				<LoadingRegion role="region" label={`Loading ${what}`}>
					<div className="space-y-2">
						{LOADING_ROWS.map((row) => (
							<Skeleton key={row} className="h-16 w-full" />
						))}
					</div>
				</LoadingRegion>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title={`We could not load the ${what}`}
					retrySubject={what}
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && state.refreshFailure !== undefined && (
				<QueryErrorAlert title="We could not refresh this list" {...state.refreshFailure} />
			)}
			{state.status === "ready" && own.length === 0 && (
				<EmptyState title={`No ${what} here yet`} headingLevel={2} description={emptyDescription} />
			)}
			{own.length > 0 && (
				<div className="space-y-4">
					{offered.length > 0 && (
						<Alert>
							<LibraryIcon aria-hidden />
							<AlertTitle>The catalog has a new text for {namesOf(offered)}</AlertTitle>
							<AlertDescription>Your text stays as it is until you decide.</AlertDescription>
							<AlertAction>
								<Button variant="outline" size="sm" render={releasesLink}>
									Compare
								</Button>
							</AlertAction>
						</Alert>
					)}
					<div className="flex flex-wrap items-center gap-3">
						<SearchInput
							id={SEARCH_ID}
							aria-label={`Search ${what}`}
							placeholder={`Search ${what}`}
							className="w-full sm:w-72"
							value={search}
							onValueChange={onSearchChange}
						/>
						{filter}
					</div>
					{noMatch ? (
						<EmptyState
							icon={<SearchXIcon />}
							title="Nothing found"
							headingLevel={2}
							description="Try fewer or other words."
							action={
								<Button ref={clearRef} variant="outline" onClick={onClear}>
									Show all {what}
								</Button>
							}
						/>
					) : (
						children((entry, move) => (
							<EntryMenu
								entry={entry}
								move={move}
								pending={pendingKeys.has(entry.key)}
								removedFocusId={headingId}
								editLink={entryLink(entry)}
								onChooseHelpsWith={
									helpsWithNothing(entry.type)
										? undefined
										: () => setLinking({ key: entry.key, open: true })
								}
								onSetState={onSetState}
								onDelete={setDeleting}
							/>
						))
					)}
				</div>
			)}
			<NewLearningEntryDialog
				types={types}
				open={newOpen}
				entries={entries}
				pending={creating}
				onOpenChange={setNewOpen}
				onCreate={onCreate}
			/>
			<EntryLinksDialog
				entry={entries.find(({ key }) => key === linking?.key) ?? null}
				side="helpsWith"
				entries={entries}
				open={linking?.open === true}
				pending={linking !== null && pendingKeys.has(linking.key)}
				onOpenChange={(open) => setLinking((current) => current && { ...current, open })}
				onSubmit={onSetHelpsWith}
			/>
			<DeleteDraftQuestion
				entry={deleting}
				onConfirm={onDelete}
				onClose={() => setDeleting(null)}
			/>
		</PageLayout>
	);
}

/** "A", "A and B", or the first three names and how many more. */
function namesOf(entries: readonly LearningRef[]) {
	const names = entries.map(({ name }) => name);
	return andList.format(
		names.length > 4 ? [...names.slice(0, 3), `${names.length - 3} more`] : names,
	);
}
