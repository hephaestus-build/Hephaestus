import { useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, useNavigate } from "@tanstack/react-router";

import { workspaceCreationOf } from "@/app/access/use-workspace-creation";
import { panelState } from "@/lib/panel-state";
import {
	instanceToolsOptions,
	useCreateWorkspace,
} from "@/modules/context/connections/use-create-workspace";
import { CreateWorkspacePage } from "@/modules/organizations/workspaces/create/CreateWorkspacePage";
import { workspaceListOptions } from "@/modules/organizations/workspaces/workspace-cache";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";
import { useAuth } from "@/runtime/auth/AuthContext";

export const Route = createFileRoute("/_authenticated/workspaces/new/")({
	head: pageHead("Create workspace"),
	component: CreateWorkspaceRoute,
});

function CreateWorkspaceRoute() {
	const navigate = useNavigate();
	const client = useQueryClient();
	const create = useCreateWorkspace(async (workspaceSlug) => {
		await client.invalidateQueries({
			queryKey: workspaceListOptions().queryKey,
			refetchType: "all",
		});
		void navigate({ to: "/w/$workspaceSlug/admin/setup", params: { workspaceSlug } });
	});
	const { isAppAdmin } = useAuth();
	const query = useQuery(instanceToolsOptions());

	return (
		<CreateWorkspacePage
			pending={create.isPending}
			onCreate={(body) => create.mutate({ body })}
			state={panelState(query, ({ creationPolicy }) => ({
				status: "ready",
				adminOnly: workspaceCreationOf(creationPolicy, isAppAdmin) === "instance-admin-only",
			}))}
		/>
	);
}
