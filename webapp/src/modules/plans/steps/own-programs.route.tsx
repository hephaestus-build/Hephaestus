import { createFileRoute } from "@tanstack/react-router";

import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";
import { MoveStepDialog } from "./MoveStepDialog";
import { OwnProgramsPage } from "./OwnProgramsPage";
import { useOwnPrograms } from "./use-own-programs";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/plans/programs")({
	head: pageHead(PAGE_LABELS["your-programs"]),
	remountDeps: ({ params }) => params,
	component: OwnProgramsRoute,
});

function OwnProgramsRoute() {
	const { workspaceSlug } = Route.useParams();
	const { page, dialog } = useOwnPrograms(workspaceSlug);
	return (
		<>
			<OwnProgramsPage state={page} />
			<MoveStepDialog {...dialog} />
		</>
	);
}
