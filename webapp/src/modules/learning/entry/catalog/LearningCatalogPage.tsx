import { Inbox, LibraryIcon, PlusIcon, SearchXIcon } from "lucide-react";
import { type ReactElement, type ReactNode, useState } from "react";
import type { LearningCatalogItem } from "@/api/types.gen";

import { MetaRow } from "@/components/patterns/content/MetaRow";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { SearchInput } from "@/components/ui/input-group";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemTitle,
} from "@/components/ui/item";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { GroupPill } from "@/domain/learning/GroupPill";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { PanelState } from "@/lib/panel-state";
import { countOf } from "@/lib/text";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

import { findsAll, typeName } from "@/modules/learning/entry/entry-words";
import type { ListChange } from "@/modules/learning/entry/EntryLinksDialog";
import type { EntryMenuProps } from "@/modules/learning/entry/EntryMenu";
import {
	type NewLearningEntry,
	NewLearningEntryDialog,
} from "@/modules/learning/entry/NewLearningEntryDialog";
import {
	SortableCatalogTree,
	UNASSIGNED_CATALOG_BUCKET,
} from "@/modules/learning/entry/SortableCatalogTree";
import { helpersOf } from "@/modules/learning/entry/what-helps";

import { CATALOG_STATE_DEFS, catalogRef } from "./catalog-entry";
import { CatalogEntryBadges } from "./CatalogEntryBadges";
import { CatalogEntryMenu } from "./CatalogEntryMenu";
import { LEARNING_TYPES } from "./learning-catalog-search";

export interface LearningCatalogPageProps {
	state: PanelState<{
		/** Every entry, the competencies first and in their order. */
		items: readonly LearningCatalogItem[];
		/** Set when the latest read failed, so `items` are the last known ones. */
		refreshFailure?: RefreshFailure;
	}>;
	/** The entries with a change on its way, by key. */
	pendingKeys: ReadonlySet<string>;
	/** The order of the competencies is on its way to the server. */
	orderPending: boolean;
	/** The route keeps it in the address. */
	search: string;
	onSearchChange: (search: string) => void;
	/** A link without content to the page of an entry. */
	entryLink: (entry: Pick<LearningCatalogItem, "key">) => ReactElement;
	/** Opens the page of the new entry, where the admin writes the text. The first save adds it. */
	onAdd: (entry: NewLearningEntry) => Promise<boolean>;
	onOrderCompetencies: (order: ListChange) => void;
	/** Runs at once. The host offers Undo. */
	onSetOffered: (item: LearningCatalogItem, offered: boolean) => void;
}

const SEARCH_ID = "learning-catalog-search";
const LOADING_ROWS = [1, 2, 3, 4, 5];

/**
 * Instance administration > Learning catalog: what Hephaestus and the instance admins offer to
 * workspaces. Each competency stands in its order with everything that helps with it, and then the
 * rest. A text opens on its own page.
 */
export function LearningCatalogPage({ state, onAdd, ...list }: LearningCatalogPageProps) {
	const [adding, setAdding] = useState(false);
	return (
		<PageLayout>
			<PageHeader
				title={PAGE_LABELS["instance-learning-catalog"]}
				description="What workspaces can take for Learning. A new workspace starts with everything that is included."
				actions={
					<Button disabled={state.status !== "ready"} onClick={() => setAdding(true)}>
						<PlusIcon />
						New entry
					</Button>
				}
			/>
			{state.status === "loading" && (
				<LoadingRegion role="region" label="Loading the catalog">
					<div className="space-y-2">
						{LOADING_ROWS.map((row) => (
							<Skeleton key={row} className="h-16 w-full" />
						))}
					</div>
				</LoadingRegion>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load the catalog"
					retrySubject="the catalog"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && (
				<>
					{state.refreshFailure !== undefined && (
						<QueryErrorAlert title="We could not refresh the catalog" {...state.refreshFailure} />
					)}
					{state.items.length === 0 ? (
						<EmptyState
							icon={<LibraryIcon />}
							title="The catalog is empty"
							headingLevel={2}
							description="Add the first entry. Workspaces can take it after you save it."
						/>
					) : (
						<Catalog items={state.items} {...list} />
					)}
					<NewLearningEntryDialog
						types={LEARNING_TYPES}
						open={adding}
						entries={state.items.map(catalogRef)}
						pending={false}
						note="You write its text on the next page. Workspaces can take it after you save it there."
						choosesHelpsWith={false}
						onOpenChange={setAdding}
						onCreate={onAdd}
					/>
				</>
			)}
		</PageLayout>
	);
}

/** One place of an entry: under one competency, or outside of them. An entry can have several. */
interface Row {
	slug: string;
	name: string;
	groupSlug: string | null;
	position: number;
	item: LearningCatalogItem;
}

/** Everything that helps with a competency, also through another entry, as a workspace finds it. */
function rowsOf(
	competencies: readonly LearningCatalogItem[],
	items: readonly LearningCatalogItem[],
): Row[] {
	const linked = items.map((item) => ({
		key: item.key,
		helpedBy: item.helpedBy.map((key) => ({ key })),
		item,
	}));
	const placed = competencies.flatMap(({ key: groupSlug }) =>
		helpersOf(groupSlug, linked).map(({ item }, position) => ({
			slug: `${groupSlug}/${item.key}`,
			name: item.name,
			groupSlug,
			position,
			item,
		})),
	);
	const keys = new Set(placed.map(({ item }) => item.key));
	return [
		...placed,
		...items
			.filter(({ key, type }) => type !== "COMPETENCY" && !keys.has(key))
			.map((item, position) => ({
				slug: item.key,
				name: item.name,
				groupSlug: null,
				position,
				item,
			})),
	];
}

function Catalog({
	items,
	pendingKeys,
	orderPending,
	search,
	onSearchChange,
	entryLink,
	onOrderCompetencies,
	onSetOffered,
}: Omit<LearningCatalogPageProps, "state" | "onAdd"> & {
	items: readonly LearningCatalogItem[];
}) {
	const clearRef = useFocusOnLeave(SEARCH_ID);
	const competencies = items.filter(({ type }) => type === "COMPETENCY");
	const competencyKeys = competencies.map(({ key }) => key);
	const rows = rowsOf(competencies, items);
	const waiting = items.filter(({ state }) => state === "RELEASE_WAITING");
	const found = items.filter(({ name, summary, type, state }) =>
		findsAll(search, [
			name,
			summary,
			typeName(type),
			definitionFor(CATALOG_STATE_DEFS, state).label,
		]),
	);
	const menu = (item: LearningCatalogItem, move?: EntryMenuProps["move"]) => (
		<CatalogEntryMenu
			name={item.name}
			offered={item.offered}
			pending={pendingKeys.has(item.key)}
			editLink={entryLink(item)}
			move={move}
			onSetOffered={(offered) => onSetOffered(item, offered)}
		/>
	);
	let content: ReactNode;
	if (search.trim() === "") {
		content = (
			<SortableCatalogTree
				groups={competencies.map((item, position) => ({
					slug: item.key,
					name: item.name,
					position,
					item,
				}))}
				entries={rows}
				groupNoun="competency"
				unassignedLabel="Helps with no competency"
				groupReorderDisabled={orderPending}
				disabledGroupSlugs={pendingKeys}
				disabledEntrySlugs={new Set(rows.map(({ slug }) => slug))}
				blockedEntryOrderBuckets={new Set(competencyKeys)}
				blockedMoveDestinationSlugs={new Set([UNASSIGNED_CATALOG_BUCKET, ...competencyKeys])}
				canOrderUnassigned={false}
				startsClosed
				showEntryReorderHandles={false}
				onReorderGroups={(to) => onOrderCompetencies({ from: competencyKeys, to })}
				// What helps is a part of the text of a competency, so its page has that order.
				onPlaceEntry={() => undefined}
				renderGroupLeading={({ item }) => (
					<GroupPill slug={item.key} icon={item.icon} color={item.color} />
				)}
				renderGroupMeta={({ item }) => <CatalogEntryBadges entry={item} />}
				renderGroupActions={({ item }, move) => menu(item, move)}
				renderEntryContent={({ item }) => <EntryText item={item} entryLink={entryLink} />}
				renderEntryActions={({ item }) => menu(item)}
				getEmptyLabel={() => "Nothing helps with it yet"}
			/>
		);
	} else if (found.length === 0) {
		content = (
			<EmptyState
				icon={<SearchXIcon />}
				title="Nothing found"
				headingLevel={2}
				description="Try fewer or other words."
				action={
					<Button ref={clearRef} variant="outline" onClick={() => onSearchChange("")}>
						Show the whole catalog
					</Button>
				}
			/>
		);
	} else {
		content = (
			<ItemGroup role="list" aria-label="Found in the catalog" variant="outline">
				{found.map((item) => (
					<Item key={item.key} role="listitem" variant="row">
						<EntryText item={item} entryLink={entryLink} />
						<ItemActions>{menu(item)}</ItemActions>
					</Item>
				))}
			</ItemGroup>
		);
	}
	return (
		<div className="space-y-4">
			{waiting.length > 0 && (
				<Alert>
					<Inbox aria-hidden />
					<AlertTitle>
						Hephaestus has a new text for{" "}
						{countOf(
							waiting.length,
							"entry that was changed here",
							"entries that were changed here",
						)}
					</AlertTitle>
					<AlertDescription>
						<p>Workspaces get yours until you decide.</p>
						<ul className="mt-2 flex flex-wrap gap-x-4 gap-y-1">
							{waiting.map((item) => (
								<li key={item.key}>
									<InlineLink render={entryLink(item)}>{item.name}</InlineLink>
								</li>
							))}
						</ul>
					</AlertDescription>
				</Alert>
			)}
			<SearchInput
				id={SEARCH_ID}
				aria-label="Search the catalog"
				placeholder="Search the catalog"
				className="w-full sm:w-72"
				value={search}
				onValueChange={onSearchChange}
			/>
			{content}
		</div>
	);
}

function EntryText({
	item,
	entryLink,
}: {
	item: LearningCatalogItem;
	entryLink: LearningCatalogPageProps["entryLink"];
}) {
	return (
		<ItemContent className="min-w-0">
			<ItemTitle className="w-full min-w-0">
				<InlineLink tone="inherit" render={entryLink(item)}>
					{item.name}
				</InlineLink>
			</ItemTitle>
			<ItemDescription>
				<MetaRow
					captions={[<span key="type">{typeName(item.type)}</span>]}
					badges={<CatalogEntryBadges entry={item} />}
				/>
			</ItemDescription>
		</ItemContent>
	);
}
