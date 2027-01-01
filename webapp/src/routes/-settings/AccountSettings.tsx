import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useNavigate } from "@tanstack/react-router";
import { useState } from "react";

import {
	getCurrentUserQueryKey,
	listLinkedIdentitiesQueryKey,
	unlinkIdentityMutation,
} from "@/api/@tanstack/react-query.gen";
import { useActiveWorkspaceSlug } from "@/app/access/use-active-workspace";
import { AccountProfile } from "@/areas/accounts/account/settings/AccountProfile";
import { DeleteAccountSetting } from "@/areas/accounts/account/settings/DeleteAccountSetting";
import { ExportDataSetting } from "@/areas/accounts/account/settings/ExportDataSetting";
import { LeaveWorkspaceSection } from "@/areas/accounts/account/settings/LeaveWorkspaceSection";
import {
	LinkedAccountsSection,
	type LinkedAccountsSectionProps,
} from "@/areas/accounts/account/settings/LinkedAccountsSection";
import { SettingsGroup } from "@/areas/accounts/account/settings/SettingsGroup";
import { useAccountDeletion } from "@/areas/accounts/hooks/use-account-deletion";
import { useLeaveWorkspace } from "@/areas/accounts/hooks/use-leave-workspace";
import { useDataExport } from "@/areas/accounts/privacy/hooks/use-data-export";
import { settingsAddress } from "@/domain/navigation/settings-pages";
import { combinePanelStates, queryLoadState } from "@/lib/panel-state";
import { problemDetailOf, type StepUpChallenge, stepUpChallengeOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { useAuth } from "@/runtime/auth/AuthContext";

import { useConnectedAccounts } from "@/areas/accounts/account/hooks/use-connected-accounts";
import { RecentSignInConfirmAccess } from "./RecentSignInConfirmAccess";
import type { SettingsPaneProps } from "./settings-pane";

export function AccountSettings({ returnTo }: SettingsPaneProps) {
	const queryClient = useQueryClient();
	const { linkAccount, userProfile, username, getUserProfilePictureUrl } = useAuth();
	const { linkedIdentitiesQuery, identityProvidersQuery } = useConnectedAccounts();
	const navigate = useNavigate();
	const dataExport = useDataExport();
	const { workspaceSlug: openWorkspace } = useActiveWorkspaceSlug();
	const leaveWorkspace = useLeaveWorkspace({
		onLeft: (left) => {
			if (left === openWorkspace) {
				// The page below belongs to the workspace, so the settings go on without it.
				void navigate({ ...settingsAddress("account", "workspaces"), replace: true });
			}
		},
	});
	const deletion = useAccountDeletion({
		onAccountDeleted: openSignInAfterDeletion,
		signInReturnTo: returnTo,
	});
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

	const linkedAccountsProps: LinkedAccountsSectionProps = {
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

	return (
		<>
			<AccountProfile
				name={userProfile && `${userProfile.firstName} ${userProfile.lastName}`.trim()}
				username={username}
				email={userProfile?.email}
				avatarUrl={getUserProfilePictureUrl()}
			/>
			<LinkedAccountsSection {...linkedAccountsProps} />
			<LeaveWorkspaceSection {...leaveWorkspace} />
			<SettingsGroup title="Your data">
				<ExportDataSetting {...dataExport} />
				<DeleteAccountSetting {...deletion} />
			</SettingsGroup>
			<RecentSignInConfirmAccess
				challenge={disconnectChallenge}
				onClose={() => setDisconnectChallenge(undefined)}
				returnTo={returnTo}
			/>
		</>
	);
}

/**
 * After deletion: a full reload to the sign-in page, which shows the notice that the deletion
 * recorded. No sign-out request: the deletion already revoked every session of the account.
 */
function openSignInAfterDeletion() {
	window.location.assign("/login");
}
