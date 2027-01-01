import { useWorkspaceCreation } from "@/areas/organizations/workspaces/hooks/use-workspace-creation";
import { NoWorkspace } from "@/components/patterns/status/NoWorkspace";
import { memberships } from "@/domain/integrations/tool-navigation";

/** "No workspace" with the step the creation policy lets this person take. */
export function NoWorkspaceContainer() {
	const creation = useWorkspaceCreation();
	return <NoWorkspace creation={creation} memberships={memberships} />;
}
