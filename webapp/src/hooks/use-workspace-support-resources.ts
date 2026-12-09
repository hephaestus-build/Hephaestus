import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { readRetry } from "@/components/common/panel-state";

import {
	getWorkspaceSupportResourcesOptions,
	getWorkspaceSupportResourcesQueryKey,
	updateWorkspaceSupportResourcesMutation,
} from "@tumaet/hephaestus-ui/query/@tanstack/react-query.gen";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

import type {
	WorkspaceSupportResourcesSectionProps,
	WorkspaceSupportResourcesState,
} from "@/components/admin/settings/WorkspaceSupportResourcesSection";

export function useWorkspaceSupportResources({ workspaceSlug }: { workspaceSlug: string }) {
	const queryClient = useQueryClient();
	const options = { path: { workspaceSlug } };
	const query = useQuery(getWorkspaceSupportResourcesOptions(options));
	const mutation = useMutation({
		...updateWorkspaceSupportResourcesMutation(),
		onSuccess: (data) => {
			// The answer is what applies now, the same shape that members read.
			queryClient.setQueryData(getWorkspaceSupportResourcesQueryKey(options), data);
			toast.success(
				data.source === "WORKSPACE"
					? "Saved. Members do not read this text yet"
					: "Saved. This workspace has no support resources of its own",
			);
		},
		onError: (error) => {
			toast.error(problemDetailOf(error, "We could not save the support resources. Try again."));
		},
	});
	let state: WorkspaceSupportResourcesState = { status: "loading" };
	if (query.data !== undefined) {
		state = { status: "ready", resources: query.data, pending: mutation.isPending };
	} else if (query.isError) {
		state = {
			status: "error",
			error: query.error,
			...readRetry(query),
		};
	}
	return {
		state,
		onSave: (text) => mutation.mutate({ ...options, body: { text } }),
	} satisfies WorkspaceSupportResourcesSectionProps;
}
