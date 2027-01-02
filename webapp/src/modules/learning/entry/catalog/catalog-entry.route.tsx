import { createFileRoute } from "@tanstack/react-router";

import { activityText } from "@/modules/learning/activities/activity-text";
import type { EntryKindText } from "@/modules/learning/entry/entry-text";
import { GroupVisualPicker } from "@/modules/learning/outcomes/GroupVisualPicker";
import { outcomeText } from "@/modules/learning/outcomes/outcome-text";
import { practiceText, resourceTextWithoutWork } from "@/modules/learning/resources/resource-text";
import { instanceAdminHead } from "@/modules/platform/navigation/shared/page-title";

import { CatalogEntryContainer } from "./CatalogEntryContainer";
import { catalogEntrySearch, type LEARNING_TYPES } from "./learning-catalog-search";

const KIND_TEXTS = {
	COMPETENCY: outcomeText,
	LEARNING_OUTCOME: outcomeText,
	ACTIVITY: activityText,
	PRACTICE: practiceText,
	GUIDE: resourceTextWithoutWork,
	EXAMPLE: resourceTextWithoutWork,
	CASE: resourceTextWithoutWork,
} satisfies Record<(typeof LEARNING_TYPES)[number], EntryKindText>;

export const Route = createFileRoute("/_authenticated/admin/learning-catalog/$key")({
	validateSearch: catalogEntrySearch,
	remountDeps: ({ params }) => params,
	head: instanceAdminHead("Learning catalog entry"),
	component: CatalogEntryRoute,
});

function CatalogEntryRoute() {
	const { key } = Route.useParams();
	const { add, name = "" } = Route.useSearch();
	return (
		<CatalogEntryContainer
			entryKey={key}
			added={add && { type: add, name }}
			kindText={(type) => KIND_TEXTS[type ?? "COMPETENCY"]}
			look={(props) => <GroupVisualPicker {...props} />}
		/>
	);
}
