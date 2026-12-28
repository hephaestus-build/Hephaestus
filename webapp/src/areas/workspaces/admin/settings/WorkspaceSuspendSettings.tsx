import { useState } from "react";

import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";

interface WorkspaceSuspendSettingsProps {
	workspaceName: string;
	pending: boolean;
	error?: unknown;
	onSuspend: () => void;
}

export function WorkspaceSuspendSettings({
	workspaceName,
	pending,
	error,
	onSuspend,
}: WorkspaceSuspendSettingsProps) {
	const [confirming, setConfirming] = useState(false);

	return (
		<Section
			size="lg"
			title="Suspend workspace"
			description="Pause sync, reviews, and feedback. An admin can resume the workspace."
		>
			{error !== undefined && (
				<QueryErrorAlert title="We could not suspend the workspace" error={error} />
			)}
			<Button variant="outline" pending={pending} onClick={() => setConfirming(true)}>
				{pending ? "Suspending…" : "Suspend workspace"}
			</Button>
			<ConfirmDialog
				subject={confirming ? workspaceName : null}
				title={(name) => `Suspend ${name}?`}
				description="Members lose access while the workspace is suspended. The synced work stays."
				confirmLabel="Suspend workspace"
				confirmVariant="default"
				onConfirm={onSuspend}
				onClose={() => setConfirming(false)}
			/>
		</Section>
	);
}
