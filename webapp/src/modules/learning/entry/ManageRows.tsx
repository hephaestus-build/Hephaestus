import type { ReactElement, ReactNode } from "react";
import type { LearningRef, ManagedLearningEntry } from "@/api/types.gen";

import { MetaRow } from "@/components/patterns/content/MetaRow";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Badge } from "@/components/ui/badge";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemTitle,
} from "@/components/ui/item";
import { accountName } from "@/domain/people/account-name";

import { entryPlace, LEARNING_STATE_DEFS } from "./manage-words";

/** What sets an entry apart: that members do not see it, or that its text is no longer the one of the catalog. */
export function EntryBadges({ entry }: { entry: ManagedLearningEntry }) {
	return (
		<>
			{entry.state !== "ACTIVE" && (
				<StatusBadge def={definitionFor(LEARNING_STATE_DEFS, entry.state)} />
			)}
			{/* Most entries come from the catalog unchanged, so only the changed ones say it. */}
			{entry.origin === "CHANGED_HERE" && <Badge variant="outline">Changed here</Badge>}
		</>
	);
}

/** "Draft saved 2 hours ago by Ada Lovelace", or nothing. */
export function DraftSaved({ entry: { draft } }: { entry: ManagedLearningEntry }) {
	return (
		draft !== null && (
			<span>
				Draft saved <RelativeTime value={draft.updatedAt} />
				{draft.updatedBy !== null && ` by ${accountName(draft.updatedBy)}`}
			</span>
		)
	);
}

export interface EntryNameProps {
	entry: ManagedLearningEntry;
	/** What the row says under the name. */
	place: ReactNode;
	entryLink: (entry: LearningRef) => ReactElement;
}

/** The name of an entry as the way to its page, with what an admin has to know about it. */
export function EntryName({ entry, place, entryLink }: EntryNameProps) {
	return (
		<ItemContent className="min-w-0">
			<ItemTitle className="w-full min-w-0">
				<InlineLink tone="inherit" render={entryLink(entry)}>
					{entry.name}
				</InlineLink>
			</ItemTitle>
			<ItemDescription>
				<MetaRow
					captions={[
						<span key="place">{place}</span>,
						entry.draft !== null && <DraftSaved key="draft" entry={entry} />,
					]}
					badges={<EntryBadges entry={entry} />}
				/>
			</ItemDescription>
		</ItemContent>
	);
}

export interface ManageRowsProps {
	/** Names the list. */
	label: string;
	entries: readonly ManagedLearningEntry[];
	entryLink: EntryNameProps["entryLink"];
	menu: (entry: ManagedLearningEntry) => ReactNode;
}

/** Entries as rows for an admin, each once, with what it helps with. */
export function ManageRows({ label, entries, entryLink, menu }: ManageRowsProps) {
	return (
		<ItemGroup role="list" aria-label={label} variant="outline">
			{entries.map((entry) => (
				<Item key={entry.key} role="listitem" variant="row">
					<EntryName entry={entry} place={entryPlace(entry)} entryLink={entryLink} />
					<ItemActions>{menu(entry)}</ItemActions>
				</Item>
			))}
		</ItemGroup>
	);
}
