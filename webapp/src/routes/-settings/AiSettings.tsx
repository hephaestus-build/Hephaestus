import { useQueryClient } from "@tanstack/react-query";
import { BrowserAssistantSetting } from "@/app/settings/BrowserAssistantSetting";
import { useBrowserAssistantSetting } from "@/app/settings/use-browser-assistant-setting";
import { panelState } from "@/lib/panel-state";
import { PracticeFeedbackSetting } from "@/modules/accounts/account/PracticeFeedbackSetting";
import { useUserSettings } from "@/modules/accounts/account/use-user-settings";
import { RecentSignInContainer } from "@/modules/accounts/signin/RecentSignInContainer";
import { PersonalUseControl } from "@/modules/ai/budgets/PersonalUseControl";
import {
	personalAiReadinessKey,
	usePersonalAiScope,
} from "@/modules/ai/budgets/use-personal-ai-scope";
import { AiChoiceSection } from "@/modules/organizations/membership/AiChoiceSection";
import { memberSetupScope } from "@/modules/organizations/membership/member-setup-cache";
import { useAiChoice } from "@/modules/organizations/membership/use-ai-choice";
import { SettingsGroup } from "@/modules/platform/navigation/shared/SettingsGroup";
import { ownReviewReadinessQueryScope } from "@/modules/reviews/history/use-own-review-readiness";
import type { SettingsPaneProps } from "./settings-pane";

export function AiSettings({ returnTo }: SettingsPaneProps) {
	const queryClient = useQueryClient();
	const rereadAiChoiceUses = () => {
		// Every workspace's setup page reads the same answer.
		void queryClient.invalidateQueries({ queryKey: memberSetupScope() });
		// The choice decides whether Hephaestus can answer outside a workspace.
		void queryClient.invalidateQueries({ queryKey: personalAiReadinessKey() });
		// Each workspace says whether a review waits for the choice.
		void queryClient.invalidateQueries({ queryKey: ownReviewReadinessQueryScope() });
	};
	const { choiceProps, aiChoice, rereadAiChoice } = useAiChoice(rereadAiChoiceUses);
	const browserAssistant = useBrowserAssistantSetting(aiChoice);
	const { control, challenge, closeChallenge } = usePersonalAiScope(aiChoice, rereadAiChoice);
	const { query, update, pending } = useUserSettings();

	return (
		<>
			<AiChoiceSection
				{...choiceProps}
				personalUse={control && <PersonalUseControl {...control} />}
			/>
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
			<RecentSignInContainer challenge={challenge} onClose={closeChallenge} returnTo={returnTo} />
		</>
	);
}
