import { useMutation, useQueryClient } from "@tanstack/react-query";
import { getFeedbackSettingsQueryKey } from "@/api/@tanstack/react-query.gen";
import { updateFeedbackSettings } from "@/api/sdk.gen";
import type { FeedbackSettings, UpdateFeedbackSettingsData } from "@/api/types.gen";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

export function useFeedbackSettingsMutation(workspaceSlug: string) {
	const queryClient = useQueryClient();
	const settingsQueryKey = getFeedbackSettingsQueryKey({ path: { workspaceSlug } });
	const mutationKey = ["workspace", workspaceSlug, "feedback-settings"] as const;

	return useMutation({
		mutationKey,
		scope: { id: `workspace:${workspaceSlug}:feedback-settings` },
		onMutate: async () => {
			await queryClient.cancelQueries({ queryKey: settingsQueryKey });
		},
		// `onMutate` runs before a change waits for its turn in the scope. The ETag is read here, when the request starts,
		// so that a second change carries the tag that the first one brought back.
		mutationFn: async (change: Pick<UpdateFeedbackSettingsData, "body" | "path">) => {
			const saved = queryClient.getQueryData<FeedbackSettings>(settingsQueryKey);
			const { data } = await updateFeedbackSettings({
				...change,
				...(saved ? { headers: { "If-Match": saved.etag } } : {}),
				throwOnError: true,
			});
			return data;
		},
		onSuccess: (updated) => {
			queryClient.setQueryData(settingsQueryKey, updated);
			toast.success(updated.deliveryStatus === "PAUSED" ? "Feedback stopped" : "Feedback started");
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
