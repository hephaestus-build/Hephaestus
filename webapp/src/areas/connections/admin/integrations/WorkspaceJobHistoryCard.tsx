import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";

import { WorkspaceSyncJobsTable, type WorkspaceSyncJobsTableProps } from "./WorkspaceSyncJobsTable";

/** "Sync history" card shell shared by the SCM, Slack and Outline integration routes. */
export function WorkspaceJobHistoryCard(props: WorkspaceSyncJobsTableProps) {
	return (
		<Card>
			<CardHeader>
				<CardTitle render={<h2>Sync history</h2>} />
			</CardHeader>
			<CardContent>
				<WorkspaceSyncJobsTable {...props} />
			</CardContent>
		</Card>
	);
}
