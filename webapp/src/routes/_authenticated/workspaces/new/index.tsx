import { useQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";

import { getProvidersOptions } from "@/api/@tanstack/react-query.gen";
import {
	type WorkspaceProvider,
	CreateWorkspacePage,
} from "@/areas/workspaces/create-workspace/CreateWorkspacePage";
import { workspaceCreationOf } from "@/areas/workspaces/hooks/use-workspace-creation";
import { pageHead } from "@/lib/page-title";
import { panelState } from "@/lib/panel-state";
import { useAuth } from "@/runtime/auth/AuthContext";

export const Route = createFileRoute("/_authenticated/workspaces/new/")({
	head: pageHead("Create workspace"),
	component: ProviderSelectionPage,
});

function ProviderSelectionPage() {
	const { isAppAdmin } = useAuth();
	const query = useQuery({
		...getProvidersOptions(),
		staleTime: 5 * 60 * 1000,
	});

	return (
		<CreateWorkspacePage
			state={panelState(query, ({ creationPolicy, available }) => {
				if (workspaceCreationOf(creationPolicy, isAppAdmin) === "instance-admin-only") {
					return { status: "ready", adminOnly: true };
				}
				const kinds = new Set(available.map((provider) => provider.kind));
				const providers: WorkspaceProvider[] = [];
				if (kinds.has("GITHUB")) {
					providers.push("github");
				}
				if (kinds.has("GITLAB")) {
					providers.push("gitlab");
				}
				return { status: "ready", providers };
			})}
		/>
	);
}
