import { createFileRoute, Outlet } from "@tanstack/react-router";

import { WorkLink } from "@/domain/items/WorkLink";
import { EntryManageContainer } from "@/modules/learning/entry/EntryManageContainer";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";
import { practiceText, resourceText } from "./resource-text";
import { addressOf, placeHash, placeOf } from "./work-place";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/learning/resources/$key",
)({
	remountDeps: ({ params }) => params,
	head: workspaceAdminHead("Learning resource"),
	component: ManageRoute,
});

function ManageRoute() {
	const { workspaceSlug, key } = Route.useParams();
	const { origin } = window.location;
	const elsewhere = resourceText({
		placeOf: (address) => placeOf(address, workspaceSlug, origin),
		addressOf: (place) => addressOf(place, workspaceSlug, origin),
		placeLink: (place) => (
			<WorkLink workspaceSlug={workspaceSlug} itemId={place.itemId} hash={placeHash(place)} />
		),
	});
	return (
		<EntryManageContainer
			workspaceSlug={workspaceSlug}
			entryKey={key}
			kind="RESOURCE"
			kindText={(type) => (type === "PRACTICE" ? practiceText : elsewhere)}
			practiceReviews={<Outlet />}
		/>
	);
}
