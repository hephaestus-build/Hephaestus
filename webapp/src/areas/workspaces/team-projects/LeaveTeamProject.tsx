import { useState } from "react";

import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";

export interface LeaveTeamProjectProps {
	teamName: string;
	/** The name of the button where a page has one for each of several teams. */
	label?: string;
	/** The leave is in flight. */
	pending?: boolean;
	/** Why the last leave did not go through. */
	error?: string;
	/** The member confirmed. Their access to the team ends at once. */
	onLeave: () => void;
}

/** The way out of a team project, after a confirmation that says what the member loses and what stays. */
export function LeaveTeamProject({
	teamName,
	label = "Leave team",
	pending = false,
	error,
	onLeave,
}: LeaveTeamProjectProps) {
	const [confirming, setConfirming] = useState<string | null>(null);
	return (
		<div className="flex flex-col items-start gap-2">
			<Button
				variant="destructive-outline"
				size="sm"
				pending={pending}
				data-agent-confirm="Takes you out of this team after you confirm."
				onClick={() => setConfirming(teamName)}
			>
				{pending ? "Leaving…" : label}
			</Button>
			{error !== undefined && !pending && (
				<Alert variant="destructive">
					<AlertDescription>{error}</AlertDescription>
				</Alert>
			)}
			<ConfirmDialog
				subject={confirming}
				title={(name) => `Leave Team ${name}?`}
				description="You can no longer read the team’s reviews, discussions and decisions. What you contributed stays with the team, except the notes that you added to versions. To come back, you need a join link or a workspace admin who adds you."
				confirmLabel="Leave team"
				onConfirm={onLeave}
				onClose={() => setConfirming(null)}
			/>
		</div>
	);
}
