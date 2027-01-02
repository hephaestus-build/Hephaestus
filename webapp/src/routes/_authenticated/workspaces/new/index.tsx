import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, useNavigate } from "@tanstack/react-router";

import {
	getInstanceToolsOptions,
	createWorkspaceMutation,
	listWorkspacesQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { CreateWorkspacePage } from "@/areas/organizations/workspaces/create-workspace/CreateWorkspacePage";
import { workspaceCreationOf } from "@/areas/organizations/workspaces/hooks/use-workspace-creation";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf, stepUpChallengeOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";
import { useAuth } from "@/runtime/auth/AuthContext";

export const Route = createFileRoute("/_authenticated/workspaces/new/")({
	head: pageHead("Create workspace"),
	component: CreateWorkspaceRoute,
});

function CreateWorkspaceRoute() {
	const navigate = useNavigate();
	const client = useQueryClient();
	const create = useMutation({
		...createWorkspaceMutation(),
		onSuccess: async ({ workspaceSlug }) => {
			await client.invalidateQueries({ queryKey: listWorkspacesQueryKey(), refetchType: "all" });
			void navigate({ to: "/w/$workspaceSlug/admin/setup", params: { workspaceSlug } });
		},
		onError: (error) => {
			if (!stepUpChallengeOf(error)) {
				toast.error(problemDetailOf(error, "Couldn’t create the workspace. Try again."));
			}
		},
	});
	const { isAppAdmin } = useAuth();
	const query = useQuery({
		...getInstanceToolsOptions(),
		staleTime: 5 * 60 * 1000,
	});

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
