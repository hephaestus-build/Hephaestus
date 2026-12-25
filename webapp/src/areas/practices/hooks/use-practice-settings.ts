import { useMutation, useQueryClient } from "@tanstack/react-query";
import {
	getFeedbackModeRollupQueryKey,
	getPracticeSettingsQueryKey,
	listPracticeGroupsQueryKey,
	listPracticesQueryKey,
	updatePracticeSettingsMutation,
} from "@/api/@tanstack/react-query.gen";
import type { PracticeSettings } from "@/api/types.gen";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { toast } from "@/lib/toast";

export function usePracticeSettingsMutation(workspaceSlug: string) {
	const queryClient = useQueryClient();
	const settingsQueryKey = getPracticeSettingsQueryKey({ path: { workspaceSlug } });
	const mutationKey = ["workspace", workspaceSlug, "practice-settings"] as const;

	return useMutation({
		...updatePracticeSettingsMutation(),
		mutationKey,
		scope: { id: `workspace:${workspaceSlug}:practice-settings` },
		onMutate: async (variables) => {
			await queryClient.cancelQueries({ queryKey: settingsQueryKey });
			const saved = queryClient.getQueryData<PracticeSettings>(settingsQueryKey);
			if (saved && !hasText(variables.headers?.["If-Match"])) {
				variables.headers = { "If-Match": saved.etag };
			}
		},
		onSuccess: (updated) => {
			queryClient.setQueryData(settingsQueryKey, updated);
			toast.success("Review settings updated");
		},
		onError: (error) => {
			if (problemStatusOf(error) === 412) {
				toast.error("The workspace default changed elsewhere", {
					description: "The latest settings were reloaded. Review your change and try again.",
				});
				return;
			}
			toast.error("We could not update the workspace default", {
				description: problemDetailOf(error),
			});
		},
		onSettled: () => {
			if (queryClient.isMutating({ mutationKey }) !== 1) {
				return;
			}
			void queryClient.invalidateQueries({ queryKey: settingsQueryKey });
			void queryClient.invalidateQueries({
				queryKey: getFeedbackModeRollupQueryKey({ path: { workspaceSlug } }),
			});
			void queryClient.invalidateQueries({
				queryKey: listPracticesQueryKey({ path: { workspaceSlug } }),
			});
			void queryClient.invalidateQueries({
				queryKey: listPracticeGroupsQueryKey({ path: { workspaceSlug } }),
			});
		},
	});
}
