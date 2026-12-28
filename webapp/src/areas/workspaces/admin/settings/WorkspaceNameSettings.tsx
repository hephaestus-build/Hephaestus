import { useState } from "react";

import { SettingGroup, SettingField } from "@/components/patterns/forms/SettingGroup";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";

interface WorkspaceNameSettingsProps {
	displayName: string;
	pending: boolean;
	error?: unknown;
	onSave: (displayName: string) => void;
}

export function WorkspaceNameSettings({
	displayName,
	pending,
	error,
	onSave,
}: WorkspaceNameSettingsProps) {
	const [draft, setDraft] = useState(displayName);
	const name = draft.trim();
	const changed = name.length > 0 && name !== displayName;

	return (
		<SettingGroup title="Name" titleHidden>
			<form
				className="space-y-3"
				onSubmit={(event) => {
					event.preventDefault();
					if (changed && !pending) {
						onSave(name);
					}
				}}
			>
				<SettingField label="Workspace name">
					<Input
						value={draft}
						onValueChange={setDraft}
						maxLength={120}
						required
						readOnly={pending}
					/>
					<Button
						type="submit"
						variant="outline"
						pending={pending}
						disabled={!changed}
						data-agent-confirm="Changes this workspace’s display name."
					>
						{pending ? "Saving…" : "Save name"}
					</Button>
				</SettingField>
				{error !== undefined && (
					<QueryErrorAlert title="We could not save the workspace name" error={error} />
				)}
			</form>
		</SettingGroup>
	);
}
