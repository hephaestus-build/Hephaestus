import { createFileRoute } from "@tanstack/react-router";

import { LearningEntryManageContainer } from "@/areas/learning/material/manage/LearningEntryManageContainer";
import { workspaceAdminHead } from "@/domain/navigation/page-title";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/learning/entries/$key",
)({
	remountDeps: ({ params }) => params,
	head: workspaceAdminHead("Learning"),
	component: LearningEntryManageRoute,
});

function LearningEntryManageRoute() {
	const { workspaceSlug, key } = Route.useParams();
	return <LearningEntryManageContainer workspaceSlug={workspaceSlug} entryKey={key} />;
}
