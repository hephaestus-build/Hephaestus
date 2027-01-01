import { useIsMutating, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
	getAccountAiChoiceOptions,
	getAccountAiChoiceQueryKey,
	updateAccountAiChoiceMutation,
} from "@/api/@tanstack/react-query.gen";
import type { AiChoiceSectionProps } from "@/areas/accounts/account/settings/AiChoiceSection";
import { useBrowserAssistantSetting } from "@/areas/accounts/privacy/hooks/use-browser-assistant-setting";
import { usePersonalAiScope } from "@/areas/accounts/privacy/hooks/use-personal-ai-scope";
import { AI_CHOICE_WORDING_VERSION } from "@/domain/learning/data-handling-defs";
import { filedUnder } from "@/lib/hooks/use-pending-mutation-ids";
import { panelState } from "@/lib/panel-state";
import { isProblemType } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

const SAVE_KEY = ["updateAccountAiChoice"];
export function useAiChoice(rereadAiChoiceUses: () => void) {
	const queryClient = useQueryClient();
	const aiChoiceQuery = useQuery(getAccountAiChoiceOptions({}));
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
	const choiceProps: AiChoiceSectionProps = {
		state: panelState(aiChoiceQuery, ({ choice }) => ({
			status: "ready" as const,
			choice: choice ?? undefined,
		})),
		onChoose: (choice) =>
			aiChoiceMutation.mutate({ body: { choice, wordingVersion: AI_CHOICE_WORDING_VERSION } }),
		pending: saving,
		personalUse: personalAiScope.control,
	};
	return {
		choiceProps,
		browserAssistant,
		challenge: personalAiScope.challenge,
		closeChallenge: personalAiScope.closeChallenge,
	};
}
