import { useState } from "react";
import { Section } from "@/components/patterns/page/Section";

import { PlainTextWithLinks } from "@/components/patterns/content/PlainTextWithLinks";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";

export type WorkspaceSupportResourcesState =
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| { status: "saved"; text: string; removing: boolean };

export interface WorkspaceSupportResourcesSectionProps {
	state: WorkspaceSupportResourcesState;
	onRemove: () => void;
	/** The id of the heading that takes focus once a removal takes this section and its button. */
	removedFocusId: string;
}

/** The text a workspace saved while its settings still asked for one. No page shows it to members. */
export function WorkspaceSupportResourcesSection({
	state,
	onRemove,
	removedFocusId,
}: WorkspaceSupportResourcesSectionProps) {
	const [confirming, setConfirming] = useState<true | null>(null);
	const keepFocusOnPage = useFocusOnLeave(removedFocusId);
	return (
		<Section
			size="lg"
			title="Support resources"
			className="max-w-2xl"
			description={
				state.status === "saved"
					? "Members see the instance’s support resources in User settings → Who runs this server. They cannot see this saved text."
					: undefined
			}
		>
			{state.status === "error" ? (
				<QueryErrorAlert
					error={state.error}
					title="We could not check if this workspace has saved support resources"
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			) : (
				<>
					<div className="rounded-lg border p-3">
						<PlainTextWithLinks text={state.text} />
					</div>
					<Button
						ref={keepFocusOnPage}
						variant="outline"
						pending={state.removing}
						onClick={() => setConfirming(true)}
					>
						{state.removing ? "Removing…" : "Remove text"}
					</Button>
				</>
			)}
			<ConfirmDialog
				subject={confirming}
				title={() => "Remove the support resources of this workspace?"}
				description="This deletes the saved text. You cannot undo this."
				confirmLabel="Remove text"
				onConfirm={onRemove}
				onClose={() => setConfirming(null)}
			/>
		</Section>
	);
}
