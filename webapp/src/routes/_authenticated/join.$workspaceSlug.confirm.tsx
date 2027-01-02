import { useMutation, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, useNavigate } from "@tanstack/react-router";
import { useEffect, useState } from "react";
import { listWorkspacesQueryKey } from "@/api/@tanstack/react-query.gen";
import { joinWorkspace, previewWorkspaceJoin } from "@/api/sdk.gen";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Button } from "@/components/ui/button";
import { problemStatusOf } from "@/lib/problem-detail";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";
import { forgetJoinToken, readJoinToken } from "@/routes/-workspace-join-token";

export const Route = createFileRoute("/_authenticated/join/$workspaceSlug/confirm")({
	validateSearch: (search): { arrival?: string } => ({
		arrival: typeof search.arrival === "string" ? search.arrival : undefined,
	}),
	head: pageHead("Join workspace"),
	component: JoinWorkspace,
});

function JoinWorkspace() {
	const { workspaceSlug } = Route.useParams();
	const { arrival } = Route.useSearch();
	return <Invitation key={arrival} workspaceSlug={workspaceSlug} arrival={arrival} />;
}

function Invitation({
	workspaceSlug,
	arrival,
}: {
	workspaceSlug: string;
	arrival: string | undefined;
}) {
	const client = useQueryClient();
	const navigate = useNavigate();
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
			await client.invalidateQueries({ queryKey: listWorkspacesQueryKey(), refetchType: "all" });
			void navigate({ to: "/w/$workspaceSlug", params: { workspaceSlug }, replace: true });
		},
	});
	const refused =
		expired || problemStatusOf(preview.error) === 404 || problemStatusOf(join.error) === 404;
	useEffect(() => {
		if (refused) {
			forgetJoinToken(workspaceSlug, arrival);
		}
	}, [refused, workspaceSlug, arrival]);
	return (
		<PageLayout width="reading">
			<PageHeader title="Join workspace" />
			{refused && <p>This invitation is unavailable. Ask a workspace admin for a new link.</p>}
			{!refused && preview.isError && (
				<div>
					<p>We could not load the invitation.</p>
					<Button onClick={() => check()}>Retry</Button>
				</div>
			)}
			{!refused && (preview.isIdle || preview.isPending) && (
				<p role="status">Checking invitation…</p>
			)}
			{!refused && preview.isSuccess && (
				<div className="space-y-4">
					<h2 className="text-xl font-medium">{preview.data.displayName}</h2>
					<p>
						You’ll join as a member. If you already belong to this workspace, your role stays the
						same.
					</p>
					{join.isError && (
						<p role="alert">We could not confirm your membership. You can try again.</p>
					)}
					<Button disabled={join.isPending} onClick={() => join.mutate()}>
						{join.isPending ? "Joining…" : "Join workspace"}
					</Button>
				</div>
			)}
		</PageLayout>
	);
}
