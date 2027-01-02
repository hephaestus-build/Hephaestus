import { SuspendedOrganization } from "@/modules/accounts/privacy/SuspendedOrganization";
import { useAccountDeletion } from "@/modules/accounts/privacy/use-account-deletion";
import { useDataExport } from "@/modules/accounts/privacy/use-data-export";
import { useAuth } from "@/runtime/auth/AuthContext";

/** What is left of the app while the organization is suspended. */
export default function SuspendedOrganizationContainer() {
	const { logout } = useAuth();
	const dataExport = useDataExport();
	const deletion = useAccountDeletion({
		solelyOwned: { status: "suspended" },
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
