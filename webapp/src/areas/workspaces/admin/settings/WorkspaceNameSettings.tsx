import { useId, useState } from "react";

import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Field, FieldLabel } from "@/components/ui/field";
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
	const inputId = useId();
	const [draft, setDraft] = useState(displayName);
	const name = draft.trim();
	const changed = name.length > 0 && name !== displayName;

	return (
		<Section size="lg" title="Name">
			<form
				className="space-y-3"
				onSubmit={(event) => {
					event.preventDefault();
					if (changed && !pending) {
						onSave(name);
					}
				}}
			>
				<Field>
					<FieldLabel htmlFor={inputId}>Workspace name</FieldLabel>
					<Input
						id={inputId}
						value={draft}
						onValueChange={setDraft}
						maxLength={120}
						required
						readOnly={pending}
					/>
				</Field>
				{error !== undefined && (
					<QueryErrorAlert title="We could not save the workspace name" error={error} />
				)}
				<Button
					type="submit"
					pending={pending}
					disabled={!changed}
					data-agent-confirm="Changes this workspace’s display name."
				>
					{pending ? "Saving…" : "Save name"}
				</Button>
			</form>
		</Section>
	);
}
