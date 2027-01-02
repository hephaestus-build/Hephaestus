import { useNavigate } from "@tanstack/react-router";
import { useActiveWorkspaceSlug } from "@/app/access/use-active-workspace";
import { useAccountDeletion } from "@/areas/accounts/account/hooks/use-account-deletion";
import { useLeaveWorkspace } from "@/areas/accounts/account/hooks/use-leave-workspace";
import { useLinkedAccounts } from "@/areas/accounts/account/hooks/use-linked-accounts";
import { AccountProfile } from "@/areas/accounts/account/settings/AccountProfile";
import { DeleteAccountSetting } from "@/areas/accounts/account/settings/DeleteAccountSetting";
import { ExportDataSetting } from "@/areas/accounts/account/settings/ExportDataSetting";
import { LeaveWorkspaceSection } from "@/areas/accounts/account/settings/LeaveWorkspaceSection";
import { LinkedAccountsSection } from "@/areas/accounts/account/settings/LinkedAccountsSection";
import { useDataExport } from "@/areas/accounts/privacy/hooks/use-data-export";
import { linkedAccountLabels } from "@/domain/items/identity-labels";
import { settingsAddress } from "@/domain/navigation/settings-pages";
import { SettingsGroup } from "@/modules/platform/navigation/shared/SettingsGroup";
import { useAuth } from "@/runtime/auth/AuthContext";
import { RecentSignInConfirmAccess } from "./RecentSignInConfirmAccess";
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
			<RecentSignInConfirmAccess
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
