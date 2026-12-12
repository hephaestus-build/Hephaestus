import { DatabaseBackupIcon } from "lucide-react";

import { Alert, AlertAction, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { formatDate } from "@/lib/dates";

export type RestoreNoticeBannerState =
	/** Nothing to say yet. The notice is a note, never a blocker, so the page shows no placeholder. */
	| { status: "loading" }
	/** The instance was never restored, the person's account is newer than the restore, or they dismissed the notice. */
	| { status: "empty" }
	| {
			status: "shown";
			/** The time of the backup that Hephaestus was restored to. */
			restorePoint: Date;
			/** The dismissal is on its way. */
			pending?: boolean;
	  }
	/** The dismissal did not reach Hephaestus, so the notice stays. */
	| { status: "error"; restorePoint: Date };

export interface RestoreNoticeBannerProps {
	state: RestoreNoticeBannerState;
	/** Hides the notice on every device. */
	onDismiss: () => void;
}

/**
 * What a person reads after an admin restored Hephaestus from a backup: the date, and what they lose
 * from their own changes. It shows once until they dismiss it, then on no device.
 */
export function RestoreNoticeBanner({ state, onDismiss }: RestoreNoticeBannerProps) {
	if (state.status === "loading" || state.status === "empty") {
		return null;
	}
	return (
		<Alert variant="warning" urgent={state.status === "error"}>
			<DatabaseBackupIcon aria-hidden />
			<AlertTitle>Hephaestus was restored to {formatDate(state.restorePoint)}.</AlertTitle>
			<AlertDescription>
				Settings, disagreements and mutes that you changed after that date may be lost. Check them,
				and change them again if you still want them.
				{state.status === "error" && " We could not hide this notice. Try again."}
			</AlertDescription>
			<AlertAction>
				<Button
					variant="outline"
					size="sm"
					onClick={onDismiss}
					disabled={state.status === "shown" && state.pending === true}
				>
					Dismiss
				</Button>
			</AlertAction>
		</Alert>
	);
}
