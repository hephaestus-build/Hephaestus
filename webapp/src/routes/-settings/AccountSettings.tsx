import { useNavigate } from "@tanstack/react-router";
import { useActiveWorkspaceSlug } from "@/app/access/use-active-workspace";
import { settingsAddress } from "@/domain/navigation/settings-pages";
import { AccountProfile } from "@/modules/accounts/account/AccountProfile";
import { DeleteAccountSetting } from "@/modules/accounts/privacy/DeleteAccountSetting";
import { ExportDataSetting } from "@/modules/accounts/privacy/ExportDataSetting";
import { linkedAccountLabels } from "@/modules/accounts/privacy/identity-labels";
import { LinkedAccountsSection } from "@/modules/accounts/privacy/LinkedAccountsSection";
import { useAccountDeletion } from "@/modules/accounts/privacy/use-account-deletion";
import { useDataExport } from "@/modules/accounts/privacy/use-data-export";
import { useLinkedAccounts } from "@/modules/accounts/privacy/use-linked-accounts";
import { RecentSignInContainer } from "@/modules/accounts/signin/RecentSignInContainer";
import { LeaveWorkspaceSection } from "@/modules/organizations/workspaces/LeaveWorkspaceSection";
import { useLeaveWorkspace } from "@/modules/organizations/workspaces/use-leave-workspace";
import { useSolelyOwnedWorkspaces } from "@/modules/organizations/workspaces/use-solely-owned-workspaces";
import { SettingsGroup } from "@/modules/platform/navigation/shared/SettingsGroup";
import { useAuth } from "@/runtime/auth/AuthContext";
import type { SettingsPaneProps } from "./settings-pane";

export function AccountSettings({ returnTo }: SettingsPaneProps) {
	const { userProfile, username, getUserProfilePictureUrl } = useAuth();
	const { linkedAccountsProps, disconnectChallenge, closeChallenge } = useLinkedAccounts(returnTo);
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
		solelyOwned: useSolelyOwnedWorkspaces(),
		onAccountDeleted: openSignInAfterDeletion,
		signInReturnTo: returnTo,
	});
	return (
		<>
			<AccountProfile
				name={userProfile && `${userProfile.firstName} ${userProfile.lastName}`.trim()}
				username={username}
				email={userProfile?.email}
				avatarUrl={getUserProfilePictureUrl()}
			/>
			<LinkedAccountsSection identityLabels={linkedAccountLabels} {...linkedAccountsProps} />
			<LeaveWorkspaceSection {...leaveWorkspace} />
			<SettingsGroup title="Your data">
				<ExportDataSetting {...dataExport} />
				<DeleteAccountSetting {...deletion} />
			</SettingsGroup>
			<RecentSignInContainer
				challenge={disconnectChallenge}
				onClose={closeChallenge}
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
