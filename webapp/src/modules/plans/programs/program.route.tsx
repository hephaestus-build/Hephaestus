import { createFileRoute, useNavigate } from "@tanstack/react-router";
import { lazy } from "react";

import { LoadOnOpen } from "@/components/patterns/content/LoadOnOpen";
import { PageBack } from "@/components/patterns/details/PageBack";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { useAllMembers } from "@/modules/organizations/workspaces/use-all-members";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";
import { nameableMembers } from "./program-members";
import { ProgramPage } from "./ProgramPage";
import { ProgramVersionDialog } from "./ProgramVersionDialog";
import { useProgram } from "./use-program";

const ProgramAudienceDialog = lazy(async () => {
	const { ProgramAudienceDialog: Dialog } = await import("./ProgramAudienceDialog");
	return { default: Dialog };
});
const ProgramContactDialog = lazy(async () => {
	const { ProgramContactDialog: Dialog } = await import("./ProgramContactDialog");
	return { default: Dialog };
});

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/plans/programs/$programId",
)({
	head: workspaceAdminHead("Program"),
	remountDeps: ({ params }) => params,
	component: ProgramRoute,
});

function ProgramRoute() {
	const { workspaceSlug, programId } = Route.useParams();
	const navigate = useNavigate();
	const { page, choosing, audience, contact, version } = useProgram(
		{ workspaceSlug, programId },
		async () =>
			navigate({ to: "/w/$workspaceSlug/admin/plans/programs", params: { workspaceSlug } }),
	);
	const everyone = useAllMembers(workspaceSlug, choosing !== undefined);
	const members =
		everyone.status === "ready"
			? { ...everyone, members: nameableMembers(everyone.members) }
			: everyone;
	return (
		<>
			<ProgramPage
				back={
					<PageBack
						parent={{
							path: `/w/${encodeURIComponent(workspaceSlug)}/admin/plans/programs`,
							name: PAGE_LABELS.programs,
						}}
					/>
				}
				state={page}
			/>
			<LoadOnOpen open={choosing === "people"}>
				<ProgramAudienceDialog {...audience} members={members} />
			</LoadOnOpen>
			<LoadOnOpen open={choosing === "contact"}>
				<ProgramContactDialog {...contact} members={members} />
			</LoadOnOpen>
			<ProgramVersionDialog {...version} />
		</>
	);
}
