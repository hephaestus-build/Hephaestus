import { useId, useState } from "react";

import { ConfirmDialog } from "@/components/common/ConfirmDialog";
import { PlainTextWithLinks } from "@/components/common/PlainTextWithLinks";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { useFocusOnLeave } from "@/components/common/use-focus-on-leave";
import { Button } from "@/components/ui/button";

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
	const id = useId();
	const [confirming, setConfirming] = useState<true | null>(null);
	const keepFocusOnPage = useFocusOnLeave(removedFocusId);
	return (
		<section aria-labelledby={`${id}-heading`} className="max-w-2xl space-y-3">
			<h2 id={`${id}-heading`} className="text-lg font-semibold">
				Support resources
			</h2>
			{state.status === "error" ? (
				<QueryErrorAlert
					error={state.error}
					title="We could not check if this workspace has saved support resources"
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			) : (
				<>
					<p className="text-sm text-muted-foreground">
						This workspace saved the text below. No page shows it to members. They read the text of
						the instance under User settings → Who runs this server.
					</p>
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
		</section>
	);
}
