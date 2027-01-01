import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import {
	getNotificationPreferencesOptions,
	getNotificationPreferencesQueryKey,
	updateNotificationPreferencesMutation,
} from "@/api/@tanstack/react-query.gen";
import type { UpdateNotificationPreferences } from "@/api/types.gen";
import {
	EmailPreferencesSection,
	type EmailPreferencesSectionProps,
} from "@/areas/accounts/account/settings/EmailPreferencesSection";
import { readRetry } from "@/lib/panel-state";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { useAuth } from "@/runtime/auth/AuthContext";

export function NotificationSettings() {
	const queryClient = useQueryClient();
	const { isAppAdmin } = useAuth();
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
	// The one writer of the notification preferences: the email choices share one ETag, so a second
	// writer would send a stale one.
	const updatePreferences = (patch: Partial<UpdateNotificationPreferences>) => {
		const current = preferencesQuery.data;
		if (current === undefined || preferencesMutation.isPending) {
			return;
		}
		const { productFeedback, productFeedbackUpdates, workspaceAlerts } = current;
		preferencesMutation.mutate({
			headers: { "If-Match": current.etag },
			body: {
				productFeedback,
				productFeedbackUpdates,
				workspaceAlerts,
				...patch,
			},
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
	return <EmailPreferencesSection isAppAdmin={isAppAdmin} state={emailPreferencesState} />;
}
