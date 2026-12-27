import { AlertCircle } from "lucide-react";
import type { FeedbackSettings, UpdateFeedbackSettingsRequest } from "@/api/types.gen";
import { WORKSPACE_DELIVERY_STATUS_DEFS } from "@/areas/practices/vocabulary/workspace-delivery-status-defs";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Switch } from "@/components/ui/switch";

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
		<Card>
			<CardHeader>
				<CardTitle>
					{/* The id is the anchor that a link to this block names. */}
					<h2 id="feedback-delivery-heading">Sending feedback</h2>
				</CardTitle>
				<CardDescription>
					This setting applies to all comments and feedback from Hephaestus in the workspace. Each
					practice’s feedback mode and its Post on the work switch still decide whether a copy
					appears on the work.
				</CardDescription>
			</CardHeader>
			<CardContent className="space-y-4">
				{paused ? (
					<Alert variant="warning" role="status">
						<AlertCircle />
						<AlertTitle>Sending is paused</AlertTitle>
						<AlertDescription>
							Reviews continue, but no new feedback goes out: not on the work, not on practice
							pages, and not in conversations. Feedback delivered before stays readable. When you
							turn sending back on, feedback withheld during the pause is not sent.
						</AlertDescription>
					</Alert>
				) : null}
				<Field orientation="horizontal">
					<FieldContent>
						<div className="flex flex-wrap items-center gap-2">
							<FieldLabel>Send feedback</FieldLabel>
							<StatusBadge
								def={definitionFor(WORKSPACE_DELIVERY_STATUS_DEFS, settings.deliveryStatus)}
							/>
						</div>
						<FieldDescription>
							Pause all comments and feedback from Hephaestus without stopping reviews or changing
							the review scope.
						</FieldDescription>
					</FieldContent>
					<Switch
						checked={!paused}
						disabled={pending}
						data-agent-confirm="Sends or pauses all feedback from Hephaestus in this workspace."
						// The switch shows the saved value, so it refuses the change and asks for it instead.
						onCheckedChange={(checked, details) => {
							details.cancel();
							onSet({ deliveryStatus: checked ? "ACTIVE" : "PAUSED" });
						}}
					/>
				</Field>
			</CardContent>
		</Card>
	);
}
