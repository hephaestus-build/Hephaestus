import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useEffect, useState } from "react";

import { joinWorkspace, previewWorkspaceJoin } from "@/api/sdk.gen";
import { problemStatusOf } from "@/lib/problem-detail";
import { forgetJoinToken, readJoinToken } from "@/modules/organizations/workspaces/join/join-token";
import { workspaceListOptions } from "@/modules/organizations/workspaces/workspace-cache";

/**
 * The invitation that this arrival brought: what it opens, and the person's own act of joining. The
 * token is sent in the body and stays out of the mutation cache.
 */
export function useWorkspaceJoin(
	workspaceSlug: string,
	arrival: string | undefined,
	onJoined: () => void,
) {
	const client = useQueryClient();
	const [expired, setExpired] = useState(false);
	function invitationToken() {
		const token = readJoinToken(workspaceSlug, arrival);
		if (token === undefined) {
			setExpired(true);
			throw new Error("Open the invitation again.");
		}
		return token;
	}
	const preview = useMutation({
		gcTime: 0,
		mutationFn: async () => {
			const response = await previewWorkspaceJoin({
				path: { workspaceSlug },
				body: { token: invitationToken() },
				throwOnError: true,
			});
			return response.data;
		},
	});
	const check = preview.mutate;
	useEffect(() => {
		check();
	}, [check]);
	const join = useMutation({
		gcTime: 0,
		mutationFn: async () =>
			joinWorkspace({
				path: { workspaceSlug },
				body: { token: invitationToken() },
				throwOnError: true,
			}),
		onSuccess: async () => {
			forgetJoinToken(workspaceSlug, arrival);
			await client.invalidateQueries({
				queryKey: workspaceListOptions().queryKey,
				refetchType: "all",
			});
			onJoined();
		},
	});
	const refused =
		expired || problemStatusOf(preview.error) === 404 || problemStatusOf(join.error) === 404;
	useEffect(() => {
		if (refused) {
			forgetJoinToken(workspaceSlug, arrival);
		}
	}, [refused, workspaceSlug, arrival]);
	return { preview, check, join, refused };
}
