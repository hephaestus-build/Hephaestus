import { useQuery } from "@tanstack/react-query";
import { Link, useNavigate } from "@tanstack/react-router";
import { useState } from "react";

import {
	getLearningVersionOptions,
	listLearningVersionsOptions,
} from "@/api/@tanstack/react-query.gen";
import { PageBack } from "@/components/patterns/details/PageBack";
import { panelState } from "@/lib/panel-state";

import { DeleteLearningEntryDialog } from "./DeleteLearningEntryDialog";
import { competenciesOf } from "./learning-words";
import { type EntryWrite, LearningEntryManagePage } from "./LearningEntryManagePage";
import { useEntryActions } from "./use-entry-actions";
import { useEntryText } from "./use-entry-text";
import { useEntryWrites } from "./use-entry-writes";

/** Learning > Manage, one competency or practice. */
export function LearningEntryManageContainer({
	workspaceSlug,
	entryKey,
}: {
	workspaceSlug: string;
	entryKey: string;
}) {
	const path = { workspaceSlug, key: entryKey };
	const navigate = useNavigate();
	const text = useEntryText(workspaceSlug, entryKey);
	const { pending, ...writes } = useEntryWrites(path, text);
	const { isChangingState, isChoosingCompetencies, deleteDialog, ...actions } = useEntryActions(
		workspaceSlug,
		{
			onDeleted: async () =>
				navigate({
					to: "/w/$workspaceSlug/admin/learning",
					params: { workspaceSlug },
					// The admin said yes to the delete, so the page does not ask about unsaved changes too.
					ignoreBlocker: true,
				}),
		},
	);

	const wasPublished = text.state.status === "ready" && text.state.entry.currentVersion !== null;
	const versions = useQuery({ ...listLearningVersionsOptions({ path }), enabled: wasPublished });
	const [reading, setReading] = useState<number | null>(null);
	const readVersion = useQuery({
		...getLearningVersionOptions({ path: { ...path, number: reading ?? 0 } }),
		enabled: reading !== null,
	});

	let pendingWrite: EntryWrite | null = pending;
	if (isChangingState) {
		pendingWrite = "STATE";
	} else if (isChoosingCompetencies) {
		pendingWrite = "COMPETENCIES";
	}

	return (
		<>
			<LearningEntryManagePage
				back={
					<PageBack
						parent={{
							path: `/w/${encodeURIComponent(workspaceSlug)}/admin/learning`,
							name: "Learning",
						}}
					/>
				}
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
				checkedBy={null}
				workflowLink={({ key }) => (
					<Link
						to="/w/$workspaceSlug/admin/workflows/$workflow"
						params={{ workspaceSlug, workflow: key }}
					/>
				)}
				competencies={competenciesOf(text.entries)}
				pending={pendingWrite}
				releaseLink={
					<Link
						to="/w/$workspaceSlug/admin/learning/releases"
						params={{ workspaceSlug }}
						search={{ entry: entryKey }}
					/>
				}
				onSetCompetencies={actions.onSetCompetencies}
				onSetState={actions.onSetState}
				onDelete={actions.onDelete}
				onReadVersion={setReading}
				onCloseVersion={() => setReading(null)}
				{...writes}
			/>
			<DeleteLearningEntryDialog {...deleteDialog} />
		</>
	);
}
