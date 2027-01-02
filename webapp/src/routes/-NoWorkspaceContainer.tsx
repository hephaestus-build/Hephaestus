import { useWorkspaceCreation } from "@/areas/organizations/workspaces/hooks/use-workspace-creation";
import { NoWorkspace } from "@/components/patterns/status/NoWorkspace";

/** "No workspace" with the step the creation policy lets this person take. */
export function NoWorkspaceContainer({ memberships }: { memberships: string }) {
	const creation = useWorkspaceCreation();
	return <NoWorkspace creation={creation} memberships={memberships} />;
}
