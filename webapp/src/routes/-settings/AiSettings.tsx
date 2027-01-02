import { useQueryClient } from "@tanstack/react-query";
import { getPersonalAiReadinessQueryKey } from "@/api/@tanstack/react-query.gen";
import { useUserSettings } from "@/areas/accounts/account/hooks/use-user-settings";
import { AiChoiceSection } from "@/areas/accounts/account/settings/AiChoiceSection";
import { BrowserAssistantSetting } from "@/areas/accounts/account/settings/BrowserAssistantSetting";
import { PracticeFeedbackSetting } from "@/areas/accounts/account/settings/PracticeFeedbackSetting";
import { useAiChoice } from "@/areas/accounts/privacy/hooks/use-ai-choice";
import { useBrowserAssistantSetting } from "@/areas/accounts/privacy/hooks/use-browser-assistant-setting";
import { practiceProfileOverviewQueryScope } from "@/areas/mentoring/conversations/feedback/practice-profile-overview-cache";
import { memberOnboardingQueryScope } from "@/areas/organizations/workspaces/hooks/use-member-onboarding";
import { panelState } from "@/lib/panel-state";
import { SettingsGroup } from "@/modules/platform/navigation/shared/SettingsGroup";
import { RecentSignInConfirmAccess } from "./RecentSignInConfirmAccess";
import type { SettingsPaneProps } from "./settings-pane";

export function AiSettings({ returnTo }: SettingsPaneProps) {
	const queryClient = useQueryClient();
	const rereadAiChoiceUses = () => {
		// Every workspace's setup page reads the same answer.
		void queryClient.invalidateQueries({ queryKey: memberOnboardingQueryScope() });
		// The choice decides whether Hephaestus can answer outside a workspace.
		void queryClient.invalidateQueries({ queryKey: getPersonalAiReadinessQueryKey({}) });
		// Practices says whether a review waits for the choice.
		void queryClient.invalidateQueries({ queryKey: practiceProfileOverviewQueryScope() });
	};
	const { choiceProps, aiChoice, challenge, closeChallenge } = useAiChoice(rereadAiChoiceUses);
	const browserAssistant = useBrowserAssistantSetting(aiChoice);
	const { query, update, pending } = useUserSettings();

	return (
		<>
			<AiChoiceSection {...choiceProps} />
			<SettingsGroup title="Where AI can act">
				<PracticeFeedbackSetting
					state={panelState(query, ({ practiceFeedbackDeliveryEnabled }) => ({
						status: "ready" as const,
						enabled: practiceFeedbackDeliveryEnabled,
						pending,
						onChange: (enabled: boolean) => update({ practiceFeedbackDeliveryEnabled: enabled }),
					}))}
				/>
				{browserAssistant && <BrowserAssistantSetting {...browserAssistant} />}
			</SettingsGroup>
			<RecentSignInConfirmAccess
				challenge={challenge}
				onClose={closeChallenge}
				returnTo={returnTo}
			/>
		</>
	);
}
