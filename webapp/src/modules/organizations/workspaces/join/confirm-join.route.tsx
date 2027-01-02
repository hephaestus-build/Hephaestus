import { createFileRoute, useNavigate } from "@tanstack/react-router";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Button } from "@/components/ui/button";
import { useWorkspaceJoin } from "@/modules/organizations/workspaces/join/use-workspace-join";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";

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
	const navigate = useNavigate();
	const { preview, check, join, refused } = useWorkspaceJoin(workspaceSlug, arrival, () => {
		void navigate({ to: "/w/$workspaceSlug", params: { workspaceSlug }, replace: true });
	});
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
