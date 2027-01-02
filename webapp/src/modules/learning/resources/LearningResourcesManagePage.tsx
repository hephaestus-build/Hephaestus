import { findsAll } from "@/modules/learning/entry/entry-words";
import { entryPlace } from "@/modules/learning/entry/manage-words";
import { ManageList, type ManageListPageProps } from "@/modules/learning/entry/ManageList";
import { ManageRows } from "@/modules/learning/entry/ManageRows";
import { RESOURCE_TYPES, type ResourceType } from "./resources-search";
import { ResourceTypeFilter } from "./ResourceTypeFilter";

export interface LearningResourcesManagePageProps extends ManageListPageProps {
	/** Undefined shows each type. */
	type?: ResourceType;
	onTypeChange: (type: ResourceType | undefined) => void;
	/** Removes the search and the type. */
	onClear: () => void;
}

/** Learning > Manage > Resources: every practice, guide, example and case in every state, by name. */
export function LearningResourcesManagePage({
	type,
	onTypeChange,
	onClear,
	...page
}: LearningResourcesManagePageProps) {
	const { state, search, entryLink } = page;
	const resources =
		state.status === "ready" ? state.entries.filter(({ kind }) => kind === "RESOURCE") : [];
	const found = resources
		.filter((entry) => type === undefined || entry.type === type)
		.filter((entry) => findsAll(search, [entry.name, entryPlace(entry)]));
	return (
		<ManageList
			{...page}
			what="resources"
			newLabel="New resource"
			types={RESOURCE_TYPES}
			description="How your team works, and what explains or shows it."
			emptyDescription="Take resources from the catalog, or write your own."
			own={resources}
			noMatch={found.length === 0}
			onClear={onClear}
			filter={
				<ResourceTypeFilter
					present={resources.map((entry) => entry.type)}
					type={type}
					onTypeChange={onTypeChange}
				/>
			}
		>
			{(menu) => <ManageRows label="Resources" entries={found} entryLink={entryLink} menu={menu} />}
		</ManageList>
	);
}
