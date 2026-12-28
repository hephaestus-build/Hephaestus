import { useMutation } from "@tanstack/react-query";
import { useState } from "react";
import { getPracticeWorkflow, savePracticeDraft } from "@/api/sdk.gen";
import type { PracticeFileCheckRequest } from "@/api/types.gen";
import { WorkspacePracticeImportDialog } from "@/areas/practices/admin/practices/WorkspacePracticeImportDialog";
import { problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { useRefreshPractices } from "./-refresh-practices";
import { folderRefusal } from "./-workflow-refusal";

export function ImportPractice({
	workspaceSlug,
	onSaved,
}: {
	workspaceSlug: string;
	onSaved?: (slug: string, version: string) => Promise<void>;
}) {
	const [open, setOpen] = useState(false);
	const refresh = useRefreshPractices(workspaceSlug);
	const save = useMutation({
		gcTime: 0,
		mutationFn: async ({
			folder,
			practiceSlug,
		}: {
			folder: PracticeFileCheckRequest;
			practiceSlug: string;
		}) => {
			const path = { workspaceSlug, practiceSlug };
			// Saving identical files can return an existing version. Check drafts as well as active practices.
			try {
				await getPracticeWorkflow({ path, throwOnError: true });
				return { exists: true } as const;
			} catch (error) {
				if (problemStatusOf(error) !== 404) {
					throw error;
				}
			}
			const { data } = await savePracticeDraft({ path, body: folder, throwOnError: true });
			const draft = data.find((row) => row.slug === practiceSlug);
			if (!draft) {
				throw new Error("We could not confirm the save. Check Review drafts.");
			}
			if (draft.state !== "DRAFT") {
				return { exists: true } as const;
			}
			return { exists: false, draft } as const;
		},
		onSuccess: async (result) => {
			if (result.exists) {
				return;
			}
			await refresh();
			setOpen(false);
			if (onSaved === undefined) {
				toast.success("Draft saved");
			} else {
				await onSaved(result.draft.slug, result.draft.versionId);
			}
			for (const warning of result.draft.warnings) {
				if (warning.message !== undefined) {
					toast.warning(warning.message);
				}
			}
		},
	});
	return (
		<WorkspacePracticeImportDialog
			open={open}
			onOpenChange={(next) => {
				if (!save.isPending) {
					save.reset();
					setOpen(next);
				}
			}}
			onReset={save.reset}
			pending={save.isPending}
			refusal={folderRefusal(save.error, save.data?.exists)}
			onImport={(folder, practiceSlug) => save.mutate({ folder, practiceSlug })}
		/>
	);
}
