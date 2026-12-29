import { AlertCircle } from "lucide-react";
import type { FeedbackSettings, UpdateFeedbackSettingsRequest } from "@/api/types.gen";
import { WORKSPACE_DELIVERY_STATUS_DEFS } from "@/areas/practices/vocabulary/workspace-delivery-status-defs";
import { SettingGroup, SettingSwitch } from "@/components/patterns/forms/SettingGroup";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";

export interface WorkspaceFeedbackSendingSettingsProps {
	settings: Pick<FeedbackSettings, "deliveryStatus">;
	pending: boolean;
	onSet: (update: UpdateFeedbackSettingsRequest) => void;
}

export function WorkspaceFeedbackSendingSettings({
	settings,
	pending,
	onSet,
}: WorkspaceFeedbackSendingSettingsProps) {
	const paused = settings.deliveryStatus === "PAUSED";

	return (
		<SettingGroup title="Sending feedback" id="feedback-delivery-heading">
			{paused ? (
				<Alert variant="warning" role="status">
					<AlertCircle />
					<AlertTitle>Sending is paused</AlertTitle>
					<AlertDescription>
						Reviews continue, but no new feedback goes out: not on the work, not on practice pages,
						and not in conversations. Feedback delivered before stays readable. When you turn
						sending back on, feedback withheld during the pause is not sent.
					</AlertDescription>
				</Alert>
			) : null}
			<SettingSwitch
				label="Send feedback"
				badge={
					<StatusBadge
						def={definitionFor(WORKSPACE_DELIVERY_STATUS_DEFS, settings.deliveryStatus)}
					/>
				}
				description="Pause comments and feedback across the workspace. Reviews continue."
				checked={!paused}
				disabled={pending}
				data-agent-confirm="Sends or pauses all feedback from Hephaestus in this workspace."
				onChange={(checked) => onSet({ deliveryStatus: checked ? "ACTIVE" : "PAUSED" })}
			/>
		</SettingGroup>
	);
}
