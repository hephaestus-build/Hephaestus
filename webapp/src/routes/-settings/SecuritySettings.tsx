import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";

import {
	listSessionsOptions,
	listSessionsQueryKey,
	revokeOtherSessionsMutation,
	revokeSessionMutation,
} from "@/api/@tanstack/react-query.gen";
import type { SessionView } from "@/api/types.gen";
import { usePasskeySettings } from "@/areas/accounts/hooks/use-passkey-settings";
import { PasskeySettings } from "@/areas/accounts/settings/PasskeySettings";
import {
	SessionsSection,
	type SessionsSectionProps,
} from "@/areas/accounts/settings/SessionsSection";
import { filedUnder, pathString, usePendingMutationIds } from "@/hooks/use-pending-mutation-ids";
import { readRetry } from "@/lib/panel-state";
import { type StepUpChallenge, stepUpChallengeOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

import { RecentSignInConfirmAccess } from "./RecentSignInConfirmAccess";
import type { SettingsPaneProps } from "./settings-pane";
import { usePasskeysApply } from "./use-passkeys-apply";

const SESSION_REVOKE_KEY = ["revokeSession"];

export function SecuritySettings({ returnTo }: SettingsPaneProps) {
	const queryClient = useQueryClient();
	const passkeys = usePasskeySettings({ signInReturnTo: returnTo });
	const passkeysApply = usePasskeysApply();
	// They stay for the visit in which the last one was removed, with what the removal answered.
	const [showsPasskeys, setShowsPasskeys] = useState(passkeysApply);
	if (passkeysApply && !showsPasskeys) {
		setShowsPasskeys(true);
	}
	const sessionsQuery = useQuery(listSessionsOptions({}));
	// Read the list again after every answer: a session can end even when its sign-out fails.
	const rereadSessionsAfterSignOut = async () =>
		queryClient.invalidateQueries({ queryKey: listSessionsQueryKey() });
	const [signOutChallenge, setSignOutChallenge] = useState<StepUpChallenge | undefined>(undefined);
	// An ended session leaves the list at once, so a failed reread cannot show it again.
	const keepSessions = (kept: (session: SessionView) => boolean) =>
		queryClient.setQueryData<SessionView[]>(listSessionsQueryKey(), (shown) => shown?.filter(kept));
	const revokeSession = useMutation({
		...filedUnder(SESSION_REVOKE_KEY, revokeSessionMutation()),
		onSuccess: (_answer, { path: { sessionId } }) => {
			keepSessions((session) => session.sessionId !== sessionId);
			toast.success("Signed out of that session");
		},
		onError: (error) => {
			const challenge = stepUpChallengeOf(error);
			if (challenge) {
				setSignOutChallenge(challenge);
				return;
			}
			toast.error("We could not sign out that session. Try again.");
		},
		onSettled: rereadSessionsAfterSignOut,
	});
	// Every revoke in flight, not only the latest: each row stays held until its own answer.
	const revokingSessionIds = usePendingMutationIds(SESSION_REVOKE_KEY, (variables) =>
		pathString(variables, "sessionId"),
	);
	const revokeOtherSessions = useMutation({
		...revokeOtherSessionsMutation(),
		onSuccess: () => {
			keepSessions((session) => session.current);
			toast.success("Signed out of all other sessions");
		},
		onError: (error) => {
			const challenge = stepUpChallengeOf(error);
			if (challenge) {
				setSignOutChallenge(challenge);
				return;
			}
			toast.error("We could not sign out your other sessions. Try again.");
		},
		onSettled: rereadSessionsAfterSignOut,
	});
	const sessionsRetry = readRetry(sessionsQuery);
	// The last list that loaded stays when a later read fails, with that failure and a retry above it.
	let sessionsState: SessionsSectionProps["state"] = { status: "loading" };
	if (sessionsQuery.data !== undefined) {
		sessionsState = {
			status: "ready",
			sessions: sessionsQuery.data,
			revokingSessionIds,
			revokingOthers: revokeOtherSessions.isPending,
			onRevoke: (sessionId) => revokeSession.mutate({ path: { sessionId } }),
			onRevokeOthers: () => revokeOtherSessions.mutate({}),
			refreshError: sessionsQuery.isError
				? { error: sessionsQuery.error, ...sessionsRetry }
				: undefined,
		};
	} else if (sessionsQuery.isError) {
		sessionsState = { status: "error", error: sessionsQuery.error, ...sessionsRetry };
	}

	return (
		<>
			{showsPasskeys && <PasskeySettings {...passkeys} />}
			<SessionsSection state={sessionsState} />
			<RecentSignInConfirmAccess
				challenge={signOutChallenge}
				onClose={() => setSignOutChallenge(undefined)}
				returnTo={returnTo}
			/>
		</>
	);
}
