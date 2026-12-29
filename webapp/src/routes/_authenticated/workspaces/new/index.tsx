import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, useNavigate } from "@tanstack/react-router";

import {
	getProvidersOptions,
	createWorkspaceWithoutSourceMutation,
	listWorkspacesQueryKey,
} from "@/api/@tanstack/react-query.gen";
import {
	type WorkspaceProvider,
	CreateWorkspacePage,
} from "@/areas/workspaces/create-workspace/CreateWorkspacePage";
import { workspaceCreationOf } from "@/areas/workspaces/hooks/use-workspace-creation";
import { pageHead } from "@/lib/page-title";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf, stepUpChallengeOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { useAuth } from "@/runtime/auth/AuthContext";

export const Route = createFileRoute("/_authenticated/workspaces/new/")({
	head: pageHead("Create workspace"),
	component: ProviderSelectionPage,
});

function ProviderSelectionPage() {
	const navigate = useNavigate();
	const client = useQueryClient();
	const create = useMutation({
		...createWorkspaceWithoutSourceMutation(),
		onSuccess: async ({ workspaceSlug }) => {
			await client.invalidateQueries({ queryKey: listWorkspacesQueryKey(), refetchType: "all" });
			void navigate({ to: "/w/$workspaceSlug", params: { workspaceSlug } });
		},
		onError: (error) => {
			if (!stepUpChallengeOf(error)) {
				toast.error(problemDetailOf(error, "We could not create the workspace. Try again."));
			}
		},
	});
	const { isAppAdmin } = useAuth();
	const query = useQuery({
		...getProvidersOptions(),
		staleTime: 5 * 60 * 1000,
	});

	return (
		<CreateWorkspacePage
			pending={create.isPending}
			onCreate={(body) => create.mutate({ body })}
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
