import { OpenFindings } from "./OpenFindings";
import { type OpenFindingsRequest, useOpenFindings } from "./use-open-findings";

/** Reads the open Findings of all work, or about one learning entry. */
export function OpenFindingsContainer({
	about,
	...request
}: OpenFindingsRequest & { about: string }) {
	return (
		<OpenFindings
			workspaceSlug={request.workspaceSlug}
			about={about}
			view={request.work === "EVERYONE" ? "workspace" : undefined}
			state={useOpenFindings(request)}
		/>
	);
}
