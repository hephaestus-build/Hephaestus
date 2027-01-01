import { useAccountDeletion } from "@/areas/accounts/hooks/use-account-deletion";
import { useDataExport } from "@/areas/accounts/hooks/use-data-export";
import { SuspendedOrganization } from "@/areas/accounts/account/settings/SuspendedOrganization";
import { useAuth } from "@/runtime/auth/AuthContext";

export default function PrivacyOnly() {
	const { logout } = useAuth();
	const dataExport = useDataExport();
	const deletion = useAccountDeletion({
		onAccountDeleted: () => window.location.assign("/login"),
		signInReturnTo: "/",
	});
	return (
		<SuspendedOrganization
			dataExport={dataExport}
			deletion={deletion}
			onSignOut={() => {
				void logout();
			}}
		/>
	);
}
