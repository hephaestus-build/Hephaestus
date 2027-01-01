import { Section } from "@/components/patterns/page/Section";

import { WorkspaceSyncJobsTable, type WorkspaceSyncJobsTableProps } from "./WorkspaceSyncJobsTable";

/** The earlier sync runs of one connection, as a place of its level. */
export function WorkspaceSyncHistory({
	id,
	...table
}: WorkspaceSyncJobsTableProps & {
	/** The address of the section, for a link from the run that the status follows. */
	id?: string;
}) {
	return (
		<Section id={id} level={3} title="Sync history">
			<WorkspaceSyncJobsTable {...table} />
		</Section>
	);
}
