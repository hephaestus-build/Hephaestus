import { useMutation, useQuery } from "@tanstack/react-query";
import { useState } from "react";

import {
	endEmergencyAccessMutation,
	listEmergencyAccessOptions,
	listEmergencyWorkspacesOptions,
	startEmergencyAccessMutation,
} from "@/api/@tanstack/react-query.gen";
import type { EmergencyVisit } from "@/api/types.gen";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf, stepUpChallengeOf, type StepUpChallenge } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** Who used emergency access to a workspace, read again each time. Nothing is read without a workspace. */
export function useEmergencyAccessHistory(workspaceId: number | undefined) {
	const options = listEmergencyAccessOptions({ path: { workspaceId: workspaceId ?? 0 } });
	const history = useQuery({
		...options,
		enabled: workspaceId !== undefined,
		gcTime: 0,
		staleTime: 0,
	});
	useQueryReadRefusal(options.queryKey, history.isError, history.error);
	return panelState(history, (grants) => ({ status: "ready" as const, grants }));
}

/** The workspaces of an organization that an admin of the server can open, and opening one. */
export function useStartEmergencyAccess(
	organizationId: number,
	{
		onStarted,
		onSignInNeeded,
	}: {
		onStarted: (workspaceId: number) => void;
		onSignInNeeded: (challenge: StepUpChallenge) => void;
	},
) {
	const options = listEmergencyWorkspacesOptions({ path: { organizationId } });
	const read = useQuery({ ...options, gcTime: 0 });
	useQueryReadRefusal(options.queryKey, read.isError, read.error);
	const start = useMutation({
		...startEmergencyAccessMutation(),
		onSuccess: (_data, { path: { workspaceId } }) => {
			toast.success("Emergency access started.");
			onStarted(workspaceId);
		},
		onError: (error) => {
			const challenge = stepUpChallengeOf(error);
			if (challenge) {
				onSignInNeeded(challenge);
			}
		},
	});
	return {
		workspaces: panelState(read, (workspaces) => ({ status: "ready" as const, workspaces })),
		pending: start.isPending,
		error:
			start.isError && !stepUpChallengeOf(start.error)
				? problemDetailOf(start.error, "We could not start emergency access. Try again.")
				: undefined,
		onStart: (workspaceId: number, reason: string) =>
			start.mutate({ path: { organizationId, workspaceId }, body: { reason } }),
	};
}

/** Ends the emergency access of the reader, which can ask for a recent sign-in. */
export function useEndEmergencyAccess(
	workspaceId: number,
	{ organizationId, grantId }: EmergencyVisit,
	onEnded: () => void,
) {
	const [challenge, setChallenge] = useState<StepUpChallenge>();
	const end = useMutation({
		...endEmergencyAccessMutation(),
		onSuccess: onEnded,
		onError: (error) => setChallenge(stepUpChallengeOf(error)),
	});
	return {
		pending: end.isPending,
		error:
			end.isError && !challenge
				? problemDetailOf(end.error, "We could not end emergency access. Try again.")
				: undefined,
		onEnd: () => end.mutate({ path: { workspaceId, organizationId, grantId } }),
		challenge,
		clearChallenge: () => setChallenge(undefined),
	};
}
