import { useQuery } from "@tanstack/react-query";
import { createFileRoute, Link } from "@tanstack/react-router";
import { z } from "zod";

import { getTeamVersionOptions } from "@/api/@tanstack/react-query.gen";
import { SubmittedVersionPage } from "@/areas/workspaces/team-place/SubmittedVersionPage";
import { capturedElementKey } from "@/areas/workspaces/team-place/team-place-entries";
import { PageError } from "@/components/common/PageError";
import { panelState } from "@/components/common/panel-state";
import { pageHead } from "@/lib/page-title";

import {
	isNotFound,
	isUuid,
} from "@/routes/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/-team-review-reads";

/** One submitted version as it was captured. `element` is the place that a citation opens. */
export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/versions/$versionId",
)({
	validateSearch: z.object({ element: z.string().optional().catch(undefined) }),
	head: pageHead("Submitted version"),
	component: SubmittedVersionRoute,
});

function SubmittedVersionRoute() {
	const { workspaceSlug, teamProjectId, versionId } = Route.useParams();
	const { element } = Route.useSearch();
	const valid = isUuid(teamProjectId) && isUuid(versionId);
	const version = useQuery({
		...getTeamVersionOptions({ path: { workspaceSlug, teamProjectId, versionId } }),
		enabled: valid,
	});

	if (!valid || isNotFound(version.error)) {
		return <PageError cause="not-found" />;
	}
	return (
		<SubmittedVersionPage
			state={panelState(version, (data) => ({
				status: "ready" as const,
				version: data.version,
				elements: data.snapshots.flatMap(({ snapshotId, elements }) =>
					elements.map(({ elementId, text }) => ({
						key: capturedElementKey({ snapshotId, elementId }),
						text,
					})),
				),
				leftOut: data.snapshots.flatMap(({ leftOut }) => leftOut),
			}))}
			citedElement={element}
			teamLink={
				<Link
					to="/w/$workspaceSlug/team-projects/$teamProjectId"
					params={{ workspaceSlug, teamProjectId }}
				/>
			}
		/>
	);
}
