import { createFileRoute } from "@tanstack/react-router";

import { EntryManageContainer } from "@/modules/learning/entry/EntryManageContainer";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";
import { activityText } from "./activity-text";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/learning/activities/$key",
)({
	remountDeps: ({ params }) => params,
	head: workspaceAdminHead("Activity"),
	component: ManageRoute,
});

function ManageRoute() {
	const { workspaceSlug, key } = Route.useParams();
	return (
		<EntryManageContainer
			workspaceSlug={workspaceSlug}
			entryKey={key}
			kind="ACTIVITY"
			kindText={() => activityText}
		/>
	);
}
