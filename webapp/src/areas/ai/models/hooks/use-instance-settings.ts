import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
	adminGetLlmSettingsOptions,
	adminGetLlmSettingsQueryKey,
	adminUpdateLlmSettingsMutation,
} from "@/api/@tanstack/react-query.gen";

import type { UpdateInstanceLlmSettingsRequest } from "@/api/types.gen";
import type { InstanceLlmSettingsCardProps } from "@/areas/ai/models/admin/instance-llm/InstanceLlmSettingsCard";
import { readRetry } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

export function useInstanceSettings() {
	const queryClient = useQueryClient();
	const settingsQuery = useQuery(adminGetLlmSettingsOptions());

	const updateSettings = useMutation({
		...adminUpdateLlmSettingsMutation(),
		onSuccess: () => {
			void queryClient.invalidateQueries({ queryKey: adminGetLlmSettingsQueryKey() });
			toast.success("Settings saved");
		},
		onError: (error) =>
			toast.error("We could not save settings", { description: problemDetailOf(error) }),
	});

	return {
		settings: settingsQuery.isError
			? undefined
			: ({
					settings: settingsQuery.data,
					loading: settingsQuery.isLoading,
					pending: updateSettings.isPending,
					onSave: (body: UpdateInstanceLlmSettingsRequest) => updateSettings.mutate({ body }),
				} satisfies InstanceLlmSettingsCardProps),
		settingsFailure: settingsQuery.isError
			? { error: settingsQuery.error, ...readRetry(settingsQuery) }
			: undefined,
	};
}
