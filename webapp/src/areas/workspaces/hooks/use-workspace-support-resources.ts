import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import {
	getWorkspaceSupportResourcesOptions,
	getWorkspaceSupportResourcesQueryKey,
	updateWorkspaceSupportResourcesMutation,
} from "@/api/@tanstack/react-query.gen";
import { readRetry } from "@/components/common/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

import type { WorkspaceSupportResourcesSectionProps } from "@/areas/workspaces/admin/settings/WorkspaceSupportResourcesSection";

/**
 * The support resources that a workspace saved itself. Undefined while it has none or the read still
 * runs: the settings page then leaves the section out.
 */
export function useWorkspaceSupportResources({
	workspaceSlug,
}: {
	workspaceSlug: string;
}): Pick<WorkspaceSupportResourcesSectionProps, "state" | "onRemove"> | undefined {
	const queryClient = useQueryClient();
	const options = { path: { workspaceSlug } };
	const resources = useQuery(getWorkspaceSupportResourcesOptions(options));
	const remove = useMutation({
		...updateWorkspaceSupportResourcesMutation(),
		onSuccess: (data) => {
			queryClient.setQueryData(getWorkspaceSupportResourcesQueryKey(options), data);
			toast.success("Support resources removed");
		},
		onError: (error) => {
			toast.error(problemDetailOf(error, "We could not remove the support resources. Try again."));
		},
	});
	const onRemove = () => remove.mutate({ ...options, body: { text: null } });
	if (resources.data === undefined) {
		return resources.isError
			? { state: { status: "error", error: resources.error, ...readRetry(resources) }, onRemove }
			: undefined;
	}
	const { source, text } = resources.data;
	return source === "WORKSPACE" && text !== undefined
		? { state: { status: "saved", text, removing: remove.isPending }, onRemove }
		: undefined;
}
