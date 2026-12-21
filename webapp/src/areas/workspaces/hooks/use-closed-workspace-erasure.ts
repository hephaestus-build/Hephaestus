import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";

import { cancelErasureMutation, scheduleErasureMutation } from "@/api/@tanstack/react-query.gen";
import { useConfirmAccess } from "@/hooks/use-confirm-access";
import { problemDetailOf, type StepUpChallenge, stepUpChallengeOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

/** An owner sets or cancels the erasure date of a closed workspace. */
export function useClosedWorkspaceErasure(workspaceSlug: string) {
	const queryClient = useQueryClient();
	// The erasure follows from this confirmation, so the server asks for a recent sign-in first.
	const [challenge, setChallenge] = useState<StepUpChallenge>();
	const confirmAccess = useConfirmAccess(challenge !== undefined);
	const refresh = async () => {
		await queryClient.invalidateQueries();
	};
	const schedule = useMutation({
		...scheduleErasureMutation(),
		onSuccess: refresh,
		onError: (e) => {
			const stepUp = stepUpChallengeOf(e);
			if (stepUp !== undefined) {
				setChallenge(stepUp);
			}
		},
	});
	const cancel = useMutation({
		...cancelErasureMutation(),
		onSuccess: async () => {
			toast.success("The workspace stays");
			await refresh();
		},
	});
	const failed = schedule.error ?? cancel.error;
	return {
		pending: schedule.isPending || cancel.isPending,
		error:
			failed == null || stepUpChallengeOf(failed) !== undefined
				? undefined
				: problemDetailOf(failed),
		onSchedule: () => {
			cancel.reset();
			schedule.mutate({ path: { workspaceSlug } });
		},
		onCancel: () => {
			schedule.reset();
			cancel.mutate({ path: { workspaceSlug } });
		},
		confirmation: {
			open: challenge !== undefined,
			onOpenChange: (open: boolean) => {
				if (!open) {
					setChallenge(undefined);
				}
			},
			maxAgeSeconds: challenge?.maxAgeSeconds,
			providers: confirmAccess.providers,
			loading: confirmAccess.loading,
			error: confirmAccess.error,
			onRetry: confirmAccess.retry,
			retrying: confirmAccess.retrying,
			onSignIn: confirmAccess.signIn,
		},
	};
}
