import { instanceEntries } from "@/lib/commands/admin-pages";
import { reportsWaiting } from "@/lib/commands/reports-waiting";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import { NavEntries } from "./NavEntries";

export interface InstanceNavigationProps {
	/** The workspace that the reader came from, which the pages keep. */
	workspaceSlug?: string;
	waitingReports?: number;
}

/** The entries of instance administration, which take the place of the workspace's in the sidebar. */
export function InstanceNavigation({ workspaceSlug, waitingReports = 0 }: InstanceNavigationProps) {
	return (
		<NavEntries
			label={PAGE_LABELS["instance-administration"]}
			showLabel
			entries={instanceEntries(workspaceSlug)}
			mark={
				waitingReports > 0
					? { id: "reports", label: reportsWaiting(waitingReports), count: waitingReports }
					: undefined
			}
		/>
	);
}
