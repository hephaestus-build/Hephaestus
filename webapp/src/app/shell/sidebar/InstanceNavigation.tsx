import { organizationEntries, instanceEntries } from "@/app/shell/commands/admin-pages";
import { reportsWaiting } from "@/app/shell/commands/reports-waiting";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";

import { NavEntries } from "./NavEntries";

export interface InstanceNavigationProps {
	/** The workspace that the reader came from, which the pages keep. */
	workspaceSlug?: string;
	organization?: boolean;
	/** An instance admin without this role has the audit log among the pages of the instance. */
	isOrganizationAdmin: boolean;
	waitingReports?: number;
}

/** The entries of instance administration, which take the place of the workspace's in the sidebar. */
export function InstanceNavigation({
	organization = false,
	isOrganizationAdmin,
	workspaceSlug,
	waitingReports = 0,
}: InstanceNavigationProps) {
	return (
		<NavEntries
			label={organization ? "Organization administration" : PAGE_LABELS["instance-administration"]}
			entries={
				organization
					? organizationEntries(workspaceSlug)
					: instanceEntries({ isOrganizationAdmin }, workspaceSlug)
			}
			mark={
				waitingReports > 0
					? { id: "reports", label: reportsWaiting(waitingReports), count: waitingReports }
					: undefined
			}
		/>
	);
}
