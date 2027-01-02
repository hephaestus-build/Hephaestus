import { findsAll } from "@/modules/learning/entry/entry-words";
import { entryPlace } from "@/modules/learning/entry/manage-words";
import { ManageList, type ManageListPageProps } from "@/modules/learning/entry/ManageList";
import { ManageRows } from "@/modules/learning/entry/ManageRows";

/** Learning > Manage > Activities: every activity of the workspace in every state, by name. */
export function LearningActivitiesManagePage(page: ManageListPageProps) {
	const { state, search, onSearchChange, entryLink } = page;
	const activities =
		state.status === "ready" ? state.entries.filter(({ kind }) => kind === "ACTIVITY") : [];
	const found = activities.filter((entry) => findsAll(search, [entry.name, entryPlace(entry)]));
	return (
		<ManageList
			{...page}
			what="activities"
			newLabel="New activity"
			types={["ACTIVITY"]}
			description="What members can try in their own work."
			emptyDescription="Take activities from the catalog, or write your own."
			own={activities}
			noMatch={found.length === 0}
			onClear={() => onSearchChange("")}
		>
			{(menu) => (
				<ManageRows label="Activities" entries={found} entryLink={entryLink} menu={menu} />
			)}
		</ManageList>
	);
}
