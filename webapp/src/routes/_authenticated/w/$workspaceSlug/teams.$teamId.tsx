import { createFileRoute, notFound } from "@tanstack/react-router";
import { pageHead } from "@/lib/page-title";
import { teamSearch } from "./-people-search";
import { TeamView } from "./-TeamView";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/teams/$teamId")({
	head: pageHead("Team"),
	validateSearch: teamSearch,
	beforeLoad: ({ params }) => {
		const teamId = Number(params.teamId);
		if (!Number.isSafeInteger(teamId) || teamId <= 0) {
			throw notFound();
		}
		return { teamId };
	},
	staticData: { workspaceAccess: { role: "MEMBER", instanceAdmin: true } },
	component: Team,
});

function Team() {
	const { workspaceSlug } = Route.useParams();
	const { teamId } = Route.useRouteContext();
	return <TeamView workspaceSlug={workspaceSlug} teamId={teamId} />;
}
