import { useIsMutating, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import {
	getAccountAiChoiceOptions,
	getAccountAiChoiceQueryKey,
	getPersonalAiReadinessQueryKey,
	updateAccountAiChoiceMutation,
} from "@/api/@tanstack/react-query.gen";
import { AiChoiceSection } from "@/areas/accounts/account/settings/AiChoiceSection";
import { BrowserAssistantSetting } from "@/areas/accounts/account/settings/BrowserAssistantSetting";
import { PracticeFeedbackSetting } from "@/areas/accounts/account/settings/PracticeFeedbackSetting";
import { SettingsGroup } from "@/areas/accounts/account/settings/SettingsGroup";
import { useBrowserAssistantSetting } from "@/areas/accounts/hooks/use-browser-assistant-setting";
import { usePersonalAiScope } from "@/areas/accounts/hooks/use-personal-ai-scope";
import { practiceProfileOverviewQueryScope } from "@/areas/mentoring/hooks/practice-profile-overview-scope";
import { memberOnboardingQueryScope } from "@/areas/organizations/workspaces/hooks/use-member-onboarding";
import { AI_CHOICE_WORDING_VERSION } from "@/components/practice-vocabulary/data-handling-defs";
import { filedUnder } from "@/hooks/use-pending-mutation-ids";
import { panelState } from "@/lib/panel-state";
import { isProblemType } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

import { RecentSignInConfirmAccess } from "./RecentSignInConfirmAccess";
import type { SettingsPaneProps } from "./settings-pane";
import { useUserSettings } from "./use-user-settings";

const SAVE_KEY = ["updateAccountAiChoice"];

export function AiSettings({ returnTo }: SettingsPaneProps) {
	const queryClient = useQueryClient();
	const aiChoiceQuery = useQuery(getAccountAiChoiceOptions({}));
	const rereadAiChoiceUses = () => {
		// Every workspace's setup page reads the same answer.
		void queryClient.invalidateQueries({ queryKey: memberOnboardingQueryScope() });
		// The choice decides whether Hephaestus can answer outside a workspace.
		void queryClient.invalidateQueries({ queryKey: getPersonalAiReadinessQueryKey({}) });
		// Practices says whether a review waits for the choice.
		void queryClient.invalidateQueries({ queryKey: practiceProfileOverviewQueryScope() });
	};
	const aiChoiceMutation = useMutation({
		...filedUnder(SAVE_KEY, updateAccountAiChoiceMutation()),
		onSuccess: (data) => {
			queryClient.setQueryData(getAccountAiChoiceQueryKey({}), data);
			rereadAiChoiceUses();
		},
		onError: (error) => {
			// The choice is saved and only its recovery record waits, so the page shows it as saved.
			if (isProblemType(error, "journal-pending")) {
				void queryClient.invalidateQueries({ queryKey: getAccountAiChoiceQueryKey({}) });
				rereadAiChoiceUses();
				return;
			}
			toast.error("We could not save your AI choice. Try again.");
		},
	});

	// A save goes on when the reader opens another section, so the choice stays locked when they return.
	const saving = useIsMutating({ mutationKey: SAVE_KEY }) > 0;

	const personalAiScope = usePersonalAiScope(aiChoiceQuery.data);

	const browserAssistant = useBrowserAssistantSetting(aiChoiceQuery.data);
	const { query, update, pending } = useUserSettings();

	return (
		<>
			<AiChoiceSection
				state={panelState(aiChoiceQuery, ({ choice }) => ({
					status: "ready" as const,
					choice: choice ?? undefined,
				}))}
				onChoose={(choice) =>
					aiChoiceMutation.mutate({
						body: { choice, wordingVersion: AI_CHOICE_WORDING_VERSION },
					})
				}
				pending={saving}
				personalUse={personalAiScope.control}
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
			<RecentSignInConfirmAccess
				challenge={personalAiScope.challenge}
				onClose={personalAiScope.closeChallenge}
				returnTo={returnTo}
			/>
		</>
	);
}
