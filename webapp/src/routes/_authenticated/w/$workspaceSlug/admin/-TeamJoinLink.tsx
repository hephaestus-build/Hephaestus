import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";

import {
	createTeamProjectJoinLinkMutation,
	getTeamProjectJoinLinkOptions,
	getTeamProjectJoinLinkQueryKey,
	revokeTeamProjectJoinLinkMutation,
} from "@/api/@tanstack/react-query.gen";
import { RevokeTeamProjectJoinLinkDialog } from "@/areas/workspaces/admin/team-projects/RevokeTeamProjectJoinLinkDialog";
import type { TeamProjectRow } from "@/areas/workspaces/admin/team-projects/team-projects";
import {
	TeamProjectJoinLink,
	type TeamProjectJoinLinkState,
} from "@/areas/workspaces/admin/team-projects/TeamProjectJoinLink";
import { panelState } from "@/components/common/panel-state";
import { copyToClipboard } from "@/lib/clipboard";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

/** The token is the fragment, which no server and no referrer sees. `/join/<workspaceSlug>` takes it from there. */
const joinUrl = (workspaceSlug: string, token: string) =>
	`${window.location.origin}/join/${encodeURIComponent(workspaceSlug)}#${token}`;

/** Reads, creates and revokes the join link of one team project. */
export function TeamJoinLink({
	workspaceSlug,
	team,
	mentorOff,
}: {
	workspaceSlug: string;
	team: TeamProjectRow;
	mentorOff: boolean;
}) {
	const queryClient = useQueryClient();
	const path = { workspaceSlug, teamId: team.id };
	const link = useQuery(getTeamProjectJoinLinkOptions({ path }));
	const [revoking, setRevoking] = useState<TeamProjectRow | null>(null);
	// A reset, so that a revoked link is not on the page while the next read runs.
	const reread = async () =>
		queryClient.resetQueries({ queryKey: getTeamProjectJoinLinkQueryKey({ path }) });
	const create = useMutation({
		...createTeamProjectJoinLinkMutation(),
		onSuccess: reread,
		onError: (error) =>
			toast.error("The join link was not created.", { description: problemDetailOf(error) }),
	});
	const revoke = useMutation({
		...revokeTeamProjectJoinLinkMutation(),
		onSuccess: reread,
		onError: (error) =>
			toast.error("The join link was not revoked.", { description: problemDetailOf(error) }),
	});

	const state: TeamProjectJoinLinkState =
		problemStatusOf(link.error) === 404
			? { status: "none" }
			: panelState(link, ({ token, expiresAt, onlyCurrentMembersCanJoin }) => ({
					status: "ready" as const,
					url: joinUrl(workspaceSlug, token),
					expiresAt,
					onlyCurrentMembersCanJoin,
				}));

	return (
		<>
			<TeamProjectJoinLink
				teamName={team.name}
				state={state}
				onCreate={() => create.mutate({ path })}
				onCopy={(url) => copyToClipboard(url, "Join link copied")}
				onRevoke={() => setRevoking(team)}
				mentorOff={mentorOff}
				pending={create.isPending || revoke.isPending}
			/>
			<RevokeTeamProjectJoinLinkDialog
				team={revoking}
				onConfirm={() => revoke.mutate({ path })}
				onClose={() => setRevoking(null)}
			/>
		</>
	);
}
