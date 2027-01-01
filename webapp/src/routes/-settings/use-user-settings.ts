import { useIsMutating, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import {
	getUserSettingsOptions,
	getUserSettingsQueryKey,
	updateUserSettingsMutation,
} from "@/api/@tanstack/react-query.gen";
import type { UpdateUserSettings, UserSettings } from "@/api/types.gen";
import { filedUnder } from "@/lib/hooks/use-pending-mutation-ids";
import { toast } from "@/lib/toast";
import { retryQuery } from "@/runtime/tanstack-query/query-defaults";

const SAVE_KEY = ["updateUserSettings"];

/** The time zone and the choice about comments, which the server saves together. */
export function useUserSettings() {
	const queryClient = useQueryClient();
	const userSettingsQueryKey = getUserSettingsQueryKey();
	const query = useQuery({
		...getUserSettingsOptions({}),
		retry: (failureCount, error) => failureCount < 1 && retryQuery(failureCount, error),
	});
	const updateSettingsMutation = useMutation({
		...filedUnder(SAVE_KEY, updateUserSettingsMutation()),
		onMutate: async () => {
			await queryClient.cancelQueries({
				queryKey: userSettingsQueryKey,
			});
		},
		onError: () => {
			toast.error("We could not update your settings. Try again.");
		},
		onSuccess: (data) => {
			queryClient.setQueryData(userSettingsQueryKey, data);
		},
		onSettled: () => {
			void queryClient.invalidateQueries({
				queryKey: userSettingsQueryKey,
			});
		},
	});

	// Every request repeats the choice about comments, so one that starts before another section's change
	// is saved would undo that change.
	const pending = useIsMutating({ mutationKey: SAVE_KEY }) > 0;

	// The time zone is sent only when it changes, because the server keeps the saved one when the
	// request has none.
	const update = (patch: Partial<UpdateUserSettings>) => {
		const current = queryClient.getQueryData<UserSettings>(userSettingsQueryKey);
		if (!current || pending) {
			return;
		}
		updateSettingsMutation.mutate({
			body: {
				practiceFeedbackDeliveryEnabled: current.practiceFeedbackDeliveryEnabled,
				...patch,
			},
		});
	};
	return { query, update, pending, write: updateSettingsMutation };
}
