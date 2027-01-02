import type { PersonalAiState } from "@/api/types.gen";
import { Button } from "@/components/ui/button";

import { SettingsRow } from "@/modules/platform/navigation/shared/SettingsGroup";

export interface PersonalUseControlProps {
	/** The person's AI readiness outside a workspace (`GET /user/personal-ai`). */
	readiness: PersonalAiState;
	onConfirm: () => void;
	onWithdraw: () => void;
	pending?: boolean;
}

function description(readiness: PersonalAiState) {
	switch (readiness) {
		case "PERSONAL_LIMIT": {
			return "Questions are paused because you reached your monthly limit. An organization administrator can change it.";
		}
		case "ORGANIZATION_LIMIT": {
			return "Questions are paused because your organization’s monthly limit applies. An organization administrator can check the budget or change the limit.";
		}
		case "INSTALLATION_LIMIT": {
			return "Questions are paused because the installation’s monthly limit applies. An instance administrator can check the budget or change the limit.";
		}
		case "CONFIRM_SCOPE": {
			return "Your AI choice covers your work in workspaces. It can also cover the questions you ask outside a workspace.";
		}
		case "AI_OFF":
		case "READY":
		case "NOT_SET_UP":
		case "CHOOSE_AI": {
			return "Your AI choice also covers the questions you ask outside a workspace.";
		}
	}
}

/**
 * Whether the person's AI choice also covers the questions they ask outside a workspace, and the one
 * control that turns it the other way. Readiness checks this before a model or a cap, so a choice
 * that is not set up yet or ready is one the person already confirmed. With no AI choice, or No AI,
 * there is nothing to confirm, so nothing shows.
 */
export function PersonalUseControl({
	readiness,
	onConfirm,
	onWithdraw,
	pending = false,
}: PersonalUseControlProps) {
	if (readiness === "CHOOSE_AI" || readiness === "AI_OFF") {
		return null;
	}
	const confirmed = readiness !== "CONFIRM_SCOPE";
	return (
		<SettingsRow label="Questions outside a workspace" description={description(readiness)}>
			<Button
				variant={confirmed ? "outline" : "default"}
				size="sm"
				pending={pending}
				onClick={confirmed ? onWithdraw : onConfirm}
			>
				{confirmed ? "Stop using it outside a workspace" : "Use it outside a workspace too"}
			</Button>
		</SettingsRow>
	);
}
