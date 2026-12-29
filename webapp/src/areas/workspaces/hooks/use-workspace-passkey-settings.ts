import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { readInFlight } from "@/lib/panel-state";

import {
	getWorkspacePasskeyPolicyOptions,
	getWorkspacePasskeyPolicyQueryKey,
	updateWorkspacePasskeyPolicyMutation,
} from "@/api/@tanstack/react-query.gen";
import { problemDetailOf } from "@/lib/problem-detail";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import { workspaceMembershipQueryOptions } from "@/runtime/auth/guard";

import type { WorkspacePasskeyPolicySectionProps } from "@/areas/workspaces/admin/settings/WorkspacePasskeyPolicySection";

export function useWorkspacePasskeySettings({
	workspaceSlug,
	outsideMembership = false,
}: {
	workspaceSlug: string;
	outsideMembership?: boolean;
}) {
	const queryClient = useQueryClient();
	const options = { path: { workspaceSlug } };
	const policy = useQuery(getWorkspacePasskeyPolicyOptions(options));
	const membership = useQuery({
		...workspaceMembershipQueryOptions(workspaceSlug),
		enabled: !outsideMembership,
	});
	const mutation = useMutation({
		...updateWorkspacePasskeyPolicyMutation(),
		onSuccess: async () => {
			await queryClient.invalidateQueries({ queryKey: getWorkspacePasskeyPolicyQueryKey(options) });
		},
	});
	const pending = readInFlight(policy) || (!outsideMembership && readInFlight(membership));
	function readPolicy(): WorkspacePasskeyPolicySectionProps["state"] {
		const membershipError = !outsideMembership && membership.isError;
		if (membershipError || policy.isError) {
			return {
				status: "error",
				error: membershipError ? membership.error : policy.error,
				pending,
				onRetry: () => {
					if (pending) {
						return;
					}
					// Read the policy and the permission together before offering a change.
					void policy.refetch({ cancelRefetch: false });
					if (!outsideMembership) {
						void membership.refetch({ cancelRefetch: false });
					}
				},
			};
		}
		if ((!outsideMembership && membership.isPending) || policy.isPending) {
			return { status: "loading" };
		}
		return {
			status: "ready",
			...policy.data,
			owner: !outsideMembership && hasMinimumWorkspaceRole(membership.data?.role, "OWNER"),
		};
	}
	return {
		state: readPolicy(),
		pending: mutation.isPending,
		saveError: mutation.isError
			? problemDetailOf(mutation.error, "We could not save the passkey policy. Try again.")
			: undefined,
		onChange: (required) => mutation.mutate({ ...options, body: { required } }),
	} satisfies WorkspacePasskeyPolicySectionProps;
}
