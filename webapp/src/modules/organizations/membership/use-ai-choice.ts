import { useIsMutating, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { updateAccountAiChoiceMutation } from "@/api/@tanstack/react-query.gen";
import { AI_CHOICE_WORDING_VERSION } from "@/domain/accounts/member-ai-choice";
import { filedUnder } from "@/lib/hooks/use-pending-mutation-ids";
import { panelState } from "@/lib/panel-state";
import { isProblemType } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import type { AiChoiceSectionProps } from "@/modules/organizations/membership/AiChoiceSection";
import { aiChoiceOptions } from "@/modules/organizations/membership/member-setup-cache";

const SAVE_KEY = ["updateAccountAiChoice"];
export function useAiChoice(rereadAiChoiceUses: () => void) {
	const queryClient = useQueryClient();
	const aiChoiceQuery = useQuery(aiChoiceOptions());
	const aiChoiceMutation = useMutation({
		...filedUnder(SAVE_KEY, updateAccountAiChoiceMutation()),
		onSuccess: (data) => {
			queryClient.setQueryData(aiChoiceOptions().queryKey, data);
			rereadAiChoiceUses();
		},
		onError: (error) => {
			// The choice is saved and only its recovery record waits, so the page shows it as saved.
			if (isProblemType(error, "journal-pending")) {
				void queryClient.invalidateQueries({ queryKey: aiChoiceOptions().queryKey });
				rereadAiChoiceUses();
				return;
			}
			toast.error("We could not save your AI choice. Try again.");
		},
	});

	// A save goes on when the reader opens another section, so the choice stays locked when they return.
	const saving = useIsMutating({ mutationKey: SAVE_KEY }) > 0;

	const choiceProps: AiChoiceSectionProps = {
		state: panelState(aiChoiceQuery, ({ choice }) => ({
			status: "ready" as const,
			choice: choice ?? undefined,
		})),
		onChoose: (choice) =>
			aiChoiceMutation.mutate({ body: { choice, wordingVersion: AI_CHOICE_WORDING_VERSION } }),
		pending: saving,
	};
	return {
		choiceProps,
		aiChoice: aiChoiceQuery.data,
		rereadAiChoice: () => {
			void queryClient.invalidateQueries({ queryKey: aiChoiceOptions().queryKey });
		},
	};
}
