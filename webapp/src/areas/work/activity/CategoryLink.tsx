import { use } from "react";

import { activityLevel, personLevel } from "@/integrations/levels/level-kinds";
import { WorkLevelLink, type WorkLevelLinkProps } from "@/integrations/levels/WorkLevelLink";

import { ActivityDetailSource } from "./activity-grammar";
import type { ActivityCategory } from "./activity-search";

export type CategoryLinkProps = Omit<WorkLevelLinkProps, "level" | "levels" | "levelSearch"> & {
	category: ActivityCategory;
	/** A login, where the link also opens the person. Without one, the category of the page's person. */
	person?: string;
	/** The connection of the row. Without one, the connection of the list around the link. */
	source?: string;
};

/**
 * The one link to the work of a category: from a tile, from a chart and from a count in the people
 * table. It opens the category's level over the page.
 */
export function CategoryLink({ category, person, source, ...props }: CategoryLinkProps) {
	const around = use(ActivityDetailSource);
	const connection = source ?? around;
	const levelSearch = connection === undefined ? undefined : { source: connection };
	return person === undefined ? (
		<WorkLevelLink {...props} level={activityLevel(category)} levelSearch={levelSearch} />
	) : (
		<WorkLevelLink
			{...props}
			levels={[personLevel(person), activityLevel(category)]}
			levelSearch={levelSearch}
		/>
	);
}
