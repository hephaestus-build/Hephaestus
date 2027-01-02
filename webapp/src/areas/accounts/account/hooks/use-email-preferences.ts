import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
	getNotificationPreferencesOptions,
	getNotificationPreferencesQueryKey,
	updateNotificationPreferencesMutation,
} from "@/api/@tanstack/react-query.gen";
import type { UpdateNotificationPreferences } from "@/api/types.gen";
import type { EmailPreferencesSectionProps } from "@/areas/accounts/account/settings/EmailPreferencesSection";
import { readRetry } from "@/lib/panel-state";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

export function useEmailPreferences(): EmailPreferencesSectionProps {
	const queryClient = useQueryClient();
	const preferencesQuery = useQuery(getNotificationPreferencesOptions());
	const preferencesMutation = useMutation({
		...updateNotificationPreferencesMutation(),
		onMutate: async () => {
			await queryClient.cancelQueries({ queryKey: getNotificationPreferencesQueryKey() });
		},
		onSuccess: async (preferences) => {
			await queryClient.cancelQueries({ queryKey: getNotificationPreferencesQueryKey() });
			queryClient.setQueryData(getNotificationPreferencesQueryKey(), preferences);
		},
		onError: async (error) => {
			await queryClient.invalidateQueries({ queryKey: getNotificationPreferencesQueryKey() });
			toast.error(
				problemStatusOf(error) === 412
					? "Your choices changed elsewhere. Review the updated choices and try again."
					: problemDetailOf(error, "We could not update your choices. Try again."),
			);
		},
	});
	const updatePreferences = (body: UpdateNotificationPreferences) => {
		const current = preferencesQuery.data;
		if (current === undefined || preferencesMutation.isPending) {
			return;
		}
		preferencesMutation.mutate({
			headers: { "If-Match": current.etag },
			body,
		});
	};
	const preferences = preferencesQuery.data;
	let emailPreferencesState: EmailPreferencesSectionProps["state"] = { status: "loading" };
	if (preferencesQuery.isError) {
		emailPreferencesState = {
			status: "error",
			error: preferencesQuery.error,
			...readRetry(preferencesQuery),
		};
	} else if (preferences !== undefined) {
		emailPreferencesState = {
			status: "ready",
			preferences,
			pending: preferencesMutation.isPending,
			onChange: updatePreferences,
		};
	}
	return { state: emailPreferencesState };
}
