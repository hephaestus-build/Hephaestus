import { useQuery } from "@tanstack/react-query";
import { Link, useNavigate } from "@tanstack/react-router";
import { type ReactNode, useState } from "react";

import {
	getLearningVersionOptions,
	listLearningVersionsOptions,
} from "@/api/@tanstack/react-query.gen";
import type { LearningKind, LearningType } from "@/api/types.gen";
import { panelState } from "@/lib/panel-state";

import { LearningBack, manageEntryLink } from "./entry-links";
import type { EntryKindText } from "./entry-text";
import { EntryManagePage, type EntryWrite } from "./EntryManagePage";
import { useEntryActions } from "./use-entry-actions";
import { useEntryText } from "./use-entry-text";
import { useEntryWrites } from "./use-entry-writes";

const LISTS = {
	OUTCOME: "/w/$workspaceSlug/admin/learning/outcomes",
	ACTIVITY: "/w/$workspaceSlug/admin/learning/activities",
	RESOURCE: "/w/$workspaceSlug/admin/learning/resources",
} as const satisfies Record<LearningKind, string>;

/** Learning > Manage, one entry. */
export function EntryManageContainer({
	workspaceSlug,
	entryKey,
	kind,
	kindText,
	practiceReviews,
}: {
	workspaceSlug: string;
	entryKey: string;
	kind: LearningKind;
	/** What an entry of this type adds to the form. No type while the entry loads. */
	kindText: (type: LearningType | undefined) => EntryKindText;
	/** What Reviews shows on the page of a practice. */
	practiceReviews?: ReactNode;
}) {
	const path = { workspaceSlug, key: entryKey };
	const navigate = useNavigate();
	const text = useEntryText(workspaceSlug, entryKey, kind);
	const { pending, ...writes } = useEntryWrites(path, text);
	const { isChangingState, isDeleting, isLinking, onSetLinks, onSetState, onDelete } =
		useEntryActions(workspaceSlug, {
			onDeleted: async () =>
				navigate({
					to: LISTS[kind],
					params: { workspaceSlug },
					// The admin said yes to the delete, so the page does not ask about unsaved changes too.
					ignoreBlocker: true,
				}),
		});

	const entry = text.state.status === "ready" ? text.state.entry : undefined;
	const wasPublished = entry !== undefined && entry.currentVersion !== null;
	const versions = useQuery({ ...listLearningVersionsOptions({ path }), enabled: wasPublished });
	const [reading, setReading] = useState<number | null>(null);
	const readVersion = useQuery({
		...getLearningVersionOptions({ path: { ...path, number: reading ?? 0 } }),
		enabled: reading !== null,
	});

	let pendingWrite: EntryWrite | null = pending;
	if (isChangingState) {
		pendingWrite = "STATE";
	} else if (isLinking) {
		pendingWrite = "LINKS";
	} else if (isDeleting) {
		pendingWrite = "DELETE";
	}

	return (
		<EntryManagePage
			back={<LearningBack workspaceSlug={workspaceSlug} kind={kind} manage />}
			state={text.state}
			versions={
				wasPublished
					? panelState(versions, (data) => ({ status: "ready" as const, versions: data }))
					: { status: "ready", versions: [] }
			}
			readingVersion={
				reading === null
					? null
					: {
							number: reading,
							text: panelState(readVersion, (version) => ({ status: "ready" as const, version })),
						}
			}
			entries={text.entries}
			kindText={kindText(entry?.type)}
			practiceReviews={practiceReviews}
			entryLink={manageEntryLink(workspaceSlug)}
			pending={pendingWrite}
			releaseLink={
				<Link
					to="/w/$workspaceSlug/admin/learning/releases"
					params={{ workspaceSlug }}
					search={{ entry: entryKey }}
				/>
			}
			onSetLinks={onSetLinks}
			onSetState={onSetState}
			onDelete={onDelete}
			onReadVersion={setReading}
			onCloseVersion={() => setReading(null)}
			{...writes}
		/>
	);
}
