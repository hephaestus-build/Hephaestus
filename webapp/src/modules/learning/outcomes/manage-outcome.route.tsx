import { createFileRoute } from "@tanstack/react-router";

import { EntryManageContainer } from "@/modules/learning/entry/EntryManageContainer";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";
import { outcomeText } from "./outcome-text";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/learning/outcomes/$key",
)({
	remountDeps: ({ params }) => params,
	head: workspaceAdminHead("Learning outcome"),
	component: ManageRoute,
});

function ManageRoute() {
	const { workspaceSlug, key } = Route.useParams();
	return (
		<EntryManageContainer
			workspaceSlug={workspaceSlug}
			entryKey={key}
			kind="OUTCOME"
			kindText={() => outcomeText}
		/>
	);
}
