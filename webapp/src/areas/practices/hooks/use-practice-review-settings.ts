import { useMutation, useQueryClient } from "@tanstack/react-query";
import {
	getReviewSettingsQueryKey,
	getWorkspaceOverviewQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { updateReviewSettings } from "@/api/sdk.gen";
import type { ReviewSettings, UpdateReviewSettingsData } from "@/api/types.gen";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { toast } from "@/lib/toast";

export function usePracticeReviewSettingsMutation(
	workspaceSlug: string,
	messages: { success: string; error: string; changedElsewhere: string },
) {
	const queryClient = useQueryClient();
	const settingsQueryKey = getReviewSettingsQueryKey({ path: { workspaceSlug } });
	const mutationKey = ["workspace", workspaceSlug, "practice-review-settings"] as const;

	return useMutation({
		mutationKey,
		scope: { id: `workspace:${workspaceSlug}:practice-review-settings` },
		onMutate: async () => {
			await queryClient.cancelQueries({ queryKey: settingsQueryKey });
		},
		// The scope queues requests after onMutate. Read the tag when this write starts.
		mutationFn: async (change: Pick<UpdateReviewSettingsData, "body" | "path" | "headers">) => {
			const saved = queryClient.getQueryData<ReviewSettings>(settingsQueryKey);
			const { data } = await updateReviewSettings({
				...change,
				...(saved && !hasText(change.headers?.["If-Match"])
					? { headers: { "If-Match": saved.etag } }
					: {}),
				throwOnError: true,
			});
			return data;
		},
		onSuccess: (updated) => {
			queryClient.setQueryData(settingsQueryKey, updated);
			toast.success(messages.success);
		},
		onError: (error) => {
			if (problemStatusOf(error) === 412) {
				toast.error(messages.changedElsewhere, {
					description: "The latest settings were reloaded. Review your change and try again.",
				});
				void queryClient.invalidateQueries({ queryKey: settingsQueryKey });
				return;
			}
			toast.error(messages.error, { description: problemDetailOf(error) });
		},
		onSettled: () => {
			if (queryClient.isMutating({ mutationKey }) !== 1) {
				return;
			}
			void queryClient.invalidateQueries({ queryKey: settingsQueryKey });
			// Review scope decides whether Get started still asks an admin to set up the workspace.
			void queryClient.invalidateQueries({
				queryKey: getWorkspaceOverviewQueryKey({ path: { workspaceSlug } }),
			});
		},
	});
}
