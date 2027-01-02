import { useMutation, useIsMutating, useQuery, useQueryClient } from "@tanstack/react-query";
import {
	resetPublicUsagePolicyMutation,
	updatePublicUsagePolicyMutation,
} from "@/api/@tanstack/react-query.gen";
import type { ProblemDetail, PublicUsagePolicy } from "@/api/types.gen";
import { filedUnder } from "@/lib/hooks/use-pending-mutation-ids";
import { readRetry } from "@/lib/panel-state";
import {
	problemDetailOf,
	stepUpChallengeOf,
	type StepUpChallenge,
	problemIsRetryable,
} from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import type {
	InstancePublicUsageCardProps,
	InstancePublicUsageState,
} from "@/modules/operations/installation/InstancePublicUsageCard";
import {
	publicUsagePolicyOptions,
	publicUsageSaved,
} from "@/modules/operations/installation/use-public-usage-published";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

const SAVE_USAGE = ["updatePublicUsagePolicy"];

export function usePublicUsagePolicy(
	setChallenge: (challenge: StepUpChallenge) => void,
): InstancePublicUsageCardProps {
	const queryClient = useQueryClient();
	const usagePolicyOptions = publicUsagePolicyOptions();
	const usagePolicyQuery = useQuery(usagePolicyOptions);
	useQueryReadRefusal(
		usagePolicyOptions.queryKey,
		usagePolicyQuery.isError,
		usagePolicyQuery.error,
	);
	const savingUsage = useIsMutating({ mutationKey: SAVE_USAGE }) > 0;
	const usageSaved = {
		onSuccess: (data: PublicUsagePolicy) => {
			// The answer of the write is the confirmed setting, even if the read after it fails. The switch is free
			// again as soon as the write settles; the read after it runs in the background.
			publicUsageSaved(queryClient, data.allowed);
			queryClient.setQueryData(usagePolicyOptions.queryKey, data);
			toast.success(data.allowed ? "The Statistics page is on" : "The Statistics page is off");
			void queryClient.invalidateQueries({ queryKey: usagePolicyOptions.queryKey });
		},
		onError: (error: ProblemDetail) => {
			const stepUp = stepUpChallengeOf(error);
			if (stepUp) {
				setChallenge(stepUp);
				return;
			}
			void queryClient.invalidateQueries({ queryKey: usagePolicyOptions.queryKey });
			toast.error(problemDetailOf(error, "We could not change the Statistics page. Try again."));
		},
	};
	const usagePolicyMutation = useMutation({
		...filedUnder(SAVE_USAGE, updatePublicUsagePolicyMutation()),
		...usageSaved,
	});
	const usageResetMutation = useMutation({
		...filedUnder(SAVE_USAGE, resetPublicUsagePolicyMutation()),
		...usageSaved,
	});
	const retryUsagePolicy = readRetry(usagePolicyQuery);
	const usagePolicy =
		usagePolicyQuery.isError && !problemIsRetryable(usagePolicyQuery.error)
			? undefined
			: usagePolicyQuery.data;
	let publicUsage: InstancePublicUsageState = { status: "loading" };
	if (usagePolicy !== undefined) {
		publicUsage = {
			status: "ready",
			allowed: usagePolicy.allowed,
			chosen: usagePolicy.chosen,
			pending: savingUsage,
			refreshFailure: usagePolicyQuery.isError
				? {
						error: usagePolicyQuery.error,
						...retryUsagePolicy,
					}
				: undefined,
		};
	} else if (usagePolicyQuery.isError) {
		publicUsage = { status: "error", error: usagePolicyQuery.error, ...retryUsagePolicy };
	}

	return {
		state: publicUsage,
		onAllowedChange: (allowed) => usagePolicyMutation.mutate({ body: { allowed } }),
		onReset: () => usageResetMutation.mutate({}),
	};
}
