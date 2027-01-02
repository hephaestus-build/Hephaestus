import { useMutation, useQuery } from "@tanstack/react-query";

import { listNotesOptions } from "@/api/@tanstack/react-query.gen";
import { removeNote, saveNote } from "@/api/sdk.gen";
import type { PersonalNote } from "@/api/types.gen";
import { lastReadState, readRetry } from "@/lib/panel-state";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { PERSONAL_READ } from "./personal-read";
import { type NoteSave, PersonalNotes } from "./PersonalNotes";

type NoteWrite = ({ action: "save" } & NoteSave) | { action: "delete"; note: PersonalNote };

export function PersonalNotesContainer({ workspaceSlug }: { workspaceSlug: string }) {
	const path = { workspaceSlug };
	const options = listNotesOptions({ path });
	const notes = useQuery({ ...options, ...PERSONAL_READ });
	useQueryReadRefusal(options.queryKey, notes.isError, notes.error);
	const write = useMutation({
		gcTime: 0,
		mutationFn: async (change: NoteWrite) => {
			if (change.action === "delete") {
				await removeNote({
					path: { ...path, id: change.note.id },
					query: { expectedRevision: change.note.revision },
					throwOnError: true,
				});
				return;
			}
			await saveNote({
				path: { ...path, id: change.id },
				body: { text: change.text, expectedRevision: change.note?.revision },
				throwOnError: true,
			});
		},
		// Also after a refusal: the note that the server has now is what the next change starts from.
		onSettled: async () => {
			await notes.refetch();
		},
	});
	return (
		<PersonalNotes
			state={lastReadState(notes, (data) => ({
				status: "ready" as const,
				notes: data,
				refreshFailure: notes.isError ? { error: notes.error, ...readRetry(notes) } : undefined,
				isMissingSavedChange: write.isSuccess && notes.dataUpdatedAt < write.submittedAt,
			}))}
			change={
				write.variables !== undefined && (write.isPending || write.isError)
					? {
							id: write.variables.note?.id,
							action: write.variables.action,
							pending: write.isPending,
							error: write.error ?? undefined,
						}
					: undefined
			}
			onSave={async (save) =>
				write
					.mutateAsync({ action: "save", ...save })
					.then(() => true)
					.catch(() => false)
			}
			onDelete={(note) => write.mutate({ action: "delete", note })}
		/>
	);
}
