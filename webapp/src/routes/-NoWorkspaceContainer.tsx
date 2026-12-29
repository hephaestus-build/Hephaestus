import { useWorkspaceCreation } from "@/areas/workspaces/hooks/use-workspace-creation";
import { NoWorkspace, type NoWorkspaceProps } from "@/components/patterns/status/NoWorkspace";

/** "No workspace" with the step the creation policy lets this person take. */
export function NoWorkspaceContainer(props: Omit<NoWorkspaceProps, "creation">) {
	const creation = useWorkspaceCreation();
	return <NoWorkspace {...props} creation={creation} />;
}
