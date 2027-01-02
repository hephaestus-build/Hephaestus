import type { ManagedLearningEntry } from "@/api/types.gen";
import { andList } from "@/lib/text";

import { findsAll, typeName } from "@/modules/learning/entry/entry-words";
import type { ListChange } from "@/modules/learning/entry/EntryLinksDialog";
import { entryPlace } from "@/modules/learning/entry/manage-words";
import { ManageList, type ManageListPageProps } from "@/modules/learning/entry/ManageList";
import { EntryBadges, EntryName, ManageRows } from "@/modules/learning/entry/ManageRows";
import {
	SortableCatalogTree,
	UNASSIGNED_CATALOG_BUCKET,
} from "@/modules/learning/entry/SortableCatalogTree";
import { GroupVisualPicker } from "./GroupVisualPicker";

export interface LearningOutcomesManagePageProps extends ManageListPageProps {
	/** The order of the competencies is on its way to the server. */
	orderPending: boolean;
	onOrderCompetencies: (order: ListChange) => void;
	/** The order of what helps with one competency. */
	onOrderHelpers: (competency: ManagedLearningEntry, order: ListChange) => void;
	onSetLook: (competency: ManagedLearningEntry, look: { icon?: string; color?: string }) => void;
}

/** One place of an entry: under one competency, or outside of them. An entry can have several. */
interface Row {
	slug: string;
	name: string;
	groupSlug: string | null;
	position: number;
	entry: ManagedLearningEntry;
	competency: ManagedLearningEntry | null;
}

const keyOf = ({ key }: { key: string }) => key;

const rowOf = (
	entry: ManagedLearningEntry,
	competency: ManagedLearningEntry | null,
	position: number,
): Row => ({
	slug: `${competency?.key ?? ""}/${entry.key}`,
	name: entry.name,
	groupSlug: competency?.key ?? null,
	position,
	entry,
	competency,
});

function rowsOf(
	competencies: readonly ManagedLearningEntry[],
	entries: readonly ManagedLearningEntry[],
): Row[] {
	const byKey = new Map(entries.map((entry) => [entry.key, entry]));
	return [
		...competencies.flatMap((competency) =>
			competency.helpedBy.flatMap((ref, position) => {
				const entry = byKey.get(ref.key);
				return entry === undefined ? [] : [rowOf(entry, competency, position)];
			}),
		),
		...entries
			.filter((entry) => entry.type === "LEARNING_OUTCOME" && entry.helpsWith.length === 0)
			.map((entry, position) => rowOf(entry, null, position)),
	];
}

/** The type, and the other places of an entry: the place of the row itself is in view. */
function rowPlace(
	{ type, helpsWith }: ManagedLearningEntry,
	competency: ManagedLearningEntry | null,
) {
	const others = helpsWith.filter(({ key }) => key !== competency?.key);
	const name = typeName(type);
	return others.length === 0
		? name
		: `${name}, also helps with ${andList.format(others.map((other) => other.name))}`;
}

/**
 * Learning > Manage > Outcomes: each competency in the order that members see, with everything that
 * helps with it. An admin sets both orders by drag, keyboard or menu. What an entry helps with is
 * chosen in a dialog, because it can stand in several places and a drop could mean "also here".
 */
export function LearningOutcomesManagePage({
	orderPending,
	onOrderCompetencies,
	onOrderHelpers,
	onSetLook,
	...page
}: LearningOutcomesManagePageProps) {
	const { state, search, onSearchChange, pendingKeys, entryLink } = page;
	const entries = state.status === "ready" ? state.entries : [];
	const outcomes = entries.filter(({ kind }) => kind === "OUTCOME");
	const competencies = outcomes
		.filter(({ type }) => type === "COMPETENCY")
		.sort((one, other) => (one.position ?? 0) - (other.position ?? 0));
	const competencyKeys = competencies.map(keyOf);
	const rows = rowsOf(competencies, entries);
	const rowBySlug = new Map(rows.map((row) => [row.slug, row]));
	const found = outcomes.filter((entry) => findsAll(search, [entry.name, entryPlace(entry)]));
	return (
		<ManageList
			{...page}
			what="outcomes"
			newLabel="New outcome"
			types={["COMPETENCY", "LEARNING_OUTCOME"]}
			description="What members can get better at, in the order that they see, with what helps."
			emptyDescription="Take outcomes from the catalog, or write your own."
			own={outcomes}
			noMatch={found.length === 0}
			onClear={() => onSearchChange("")}
		>
			{(menu) =>
				search.trim() === "" ? (
					<SortableCatalogTree
						groups={competencies.map((entry, position) => ({
							slug: entry.key,
							name: entry.name,
							position,
							entry,
						}))}
						entries={rows}
						groupNoun="competency"
						unassignedLabel="Outcomes without a competency"
						groupReorderDisabled={orderPending}
						disabledGroupSlugs={pendingKeys}
						disabledEntrySlugs={
							new Set(
								rows
									.filter(
										({ entry, competency }) =>
											pendingKeys.has(entry.key) ||
											(competency !== null && pendingKeys.has(competency.key)),
									)
									.map(({ slug }) => slug),
							)
						}
						blockedEntryOrderBuckets={pendingKeys}
						canOrderUnassigned={false}
						blockedMoveDestinationSlugs={new Set([UNASSIGNED_CATALOG_BUCKET, ...competencyKeys])}
						showEntryReorderHandles
						onReorderGroups={(to) => onOrderCompetencies({ from: competencyKeys, to })}
						onPlaceEntry={(slug, _competencyKey, position) => {
							const row = rowBySlug.get(slug);
							if (row?.competency == null) {
								return;
							}
							const from = row.competency.helpedBy.map(keyOf);
							const to = from.filter((key) => key !== row.entry.key);
							to.splice(position, 0, row.entry.key);
							onOrderHelpers(row.competency, { from, to });
						}}
						renderGroupLeading={({ entry }) => (
							<GroupVisualPicker
								name={entry.name}
								icon={entry.icon}
								color={entry.color}
								savesOnChange
								onChange={(look) => onSetLook(entry, look)}
								disabled={pendingKeys.has(entry.key)}
							/>
						)}
						renderGroupMeta={({ entry }) => <EntryBadges entry={entry} />}
						renderGroupActions={({ entry }, move) => menu(entry, move)}
						renderEntryContent={({ entry, competency }) => (
							<EntryName entry={entry} place={rowPlace(entry, competency)} entryLink={entryLink} />
						)}
						renderEntryActions={({ entry, competency }, move) =>
							menu(entry, competency === null ? undefined : move)
						}
						getEmptyLabel={() => "Nothing helps with it yet"}
					/>
				) : (
					<ManageRows label="Outcomes" entries={found} entryLink={entryLink} menu={menu} />
				)
			}
		</ManageList>
	);
}
