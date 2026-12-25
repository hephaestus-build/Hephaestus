import { useMutation, useQueryClient } from "@tanstack/react-query";
import {
	getFeedbackSettingsQueryKey,
	updateFeedbackSettingsMutation,
} from "@/api/@tanstack/react-query.gen";
import type { FeedbackSettings } from "@/api/types.gen";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { toast } from "@/lib/toast";

export function useFeedbackSettingsMutation(workspaceSlug: string) {
	const queryClient = useQueryClient();
	const settingsQueryKey = getFeedbackSettingsQueryKey({ path: { workspaceSlug } });
	const mutationKey = ["workspace", workspaceSlug, "feedback-settings"] as const;

	return useMutation({
		...updateFeedbackSettingsMutation(),
		mutationKey,
		scope: { id: `workspace:${workspaceSlug}:feedback-settings` },
		onMutate: async (variables) => {
			await queryClient.cancelQueries({ queryKey: settingsQueryKey });
			const saved = queryClient.getQueryData<FeedbackSettings>(settingsQueryKey);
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
				toast.error("The settings for sending feedback changed elsewhere", {
					description: "The latest settings were reloaded. Review your change and try again.",
				});
				return;
			}
			toast.error("We could not update the settings for sending feedback", {
				description: problemDetailOf(error),
			});
		},
		onSettled: () => {
			if (queryClient.isMutating({ mutationKey }) !== 1) {
				return;
			}
			void queryClient.invalidateQueries({ queryKey: settingsQueryKey });
		},
	});
}
