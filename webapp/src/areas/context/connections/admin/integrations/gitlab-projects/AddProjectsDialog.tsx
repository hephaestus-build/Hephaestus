import { FolderGitIcon } from "lucide-react";

import {
	AddEntriesDialog,
	type AddEntriesDialogProps,
} from "@/areas/context/connections/admin/integrations/AddEntriesDialog";

export function AddProjectsDialog(props: AddEntriesDialogProps) {
	return (
		<AddEntriesDialog
			{...props}
			noun={{ one: "project", many: "projects" }}
			tool="GitLab"
			description={
				<p>
					Select the GitLab projects to sync. Members of a selected project join the workspace after
					its next sync.
				</p>
			}
			emptyDescription={
				<>
					This list shows the projects in the group that the token can read and that you haven’t
					added yet. To grant access, add the account of the token to the project in GitLab. Then
					reopen this dialog.
				</>
			}
			renderIcon={() => <FolderGitIcon aria-hidden className="size-4 shrink-0" />}
		/>
	);
}
