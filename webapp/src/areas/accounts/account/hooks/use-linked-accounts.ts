import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import {
	getCurrentUserQueryKey,
	listLinkedIdentitiesQueryKey,
	unlinkIdentityMutation,
} from "@/api/@tanstack/react-query.gen";
import { useConnectedAccounts } from "@/areas/accounts/account/hooks/use-connected-accounts";
import type { LinkedAccountsSectionProps } from "@/areas/accounts/account/settings/LinkedAccountsSection";
import { combinePanelStates, queryLoadState } from "@/lib/panel-state";
import { problemDetailOf, type StepUpChallenge, stepUpChallengeOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { useAuth } from "@/runtime/auth/AuthContext";

export function useLinkedAccounts(returnTo: string) {
	const queryClient = useQueryClient();
	const { linkAccount } = useAuth();
	const { linkedIdentitiesQuery, identityProvidersQuery } = useConnectedAccounts();
	// Disconnect a federated identity. The server enforces the lockout guard (409 on the last
	// identity) and ownership; the UI also disables that case. It also asks for a recent sign-in.
	const [disconnectChallenge, setDisconnectChallenge] = useState<StepUpChallenge | undefined>(
		undefined,
	);
	const unlinkMutation = useMutation({
		...unlinkIdentityMutation(),
		onSuccess: () => {
			void queryClient.invalidateQueries({ queryKey: listLinkedIdentitiesQueryKey({}) });
			// The primary identity (avatar, username) the app shows may have been the one removed.
			void queryClient.invalidateQueries({ queryKey: getCurrentUserQueryKey() });
			toast.success("Account disconnected");
		},
		onError: (error) => {
			const challenge = stepUpChallengeOf(error);
			if (challenge) {
				setDisconnectChallenge(challenge);
				return;
			}
			toast.error(problemDetailOf(error, "We could not disconnect that account. Try again."));
		},
	});

	const linkedAccountsProps: Omit<LinkedAccountsSectionProps, "identityLabels"> = {
		identities: linkedIdentitiesQuery.data ?? [],
		providers: identityProvidersQuery.data ?? [],
		onLink: (registrationId) => linkAccount(registrationId, returnTo),
		// Guard against a double-submit: the trigger uses aria-disabled (kept focusable for the
		// busy announcement), which does not block clicks, so a mid-flight re-confirm would fire a
		// second DELETE against the already-removed row.
		onUnlink: (id) => {
			if (!unlinkMutation.isPending) {
				unlinkMutation.mutate({ path: { id } });
			}
		},
		unlinkingId: unlinkMutation.isPending ? unlinkMutation.variables.path.id : null,
		state: combinePanelStates([
			queryLoadState(linkedIdentitiesQuery),
			queryLoadState(identityProvidersQuery),
		]),
	};

	return {
		linkedAccountsProps,
		disconnectChallenge,
		closeChallenge: () => setDisconnectChallenge(undefined),
	};
}
