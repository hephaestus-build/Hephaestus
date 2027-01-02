import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
	adminSendTestEmailMutation,
	getEmailStatusOptions,
	getEmailStatusQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import type { InstanceEmailCardProps } from "./InstanceEmailCard";

export function useInstanceEmail(): InstanceEmailCardProps {
	const queryClient = useQueryClient();
	const emailState = panelState(useQuery(getEmailStatusOptions()), (email) => ({
		status: "ready" as const,
		email,
	}));

	const testEmailMutation = useMutation({
		...adminSendTestEmailMutation(),
		// A test email is the newest email too.
		onSettled: () => {
			void queryClient.invalidateQueries({ queryKey: getEmailStatusQueryKey() });
		},
		// The card reports each outcome. Only a failed request gets a toast, so no outcome is reported twice.
		onError: (error) => {
			toast.error(problemDetailOf(error, "We could not send the test email. Try again."));
		},
	});

	return {
		state: emailState,
		pending: testEmailMutation.isPending,
		result: testEmailMutation.data,
		onSendTest: (to) => testEmailMutation.mutate({ body: { to } }),
	};
}
