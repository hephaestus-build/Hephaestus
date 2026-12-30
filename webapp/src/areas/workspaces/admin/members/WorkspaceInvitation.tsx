import { Button } from "@/components/ui/button";

export type WorkspaceInvitationState =
	| { status: "loading" }
	| { status: "error"; retry: () => void }
	| {
			status: "ready";
			pending: boolean;
			copy?: (() => void) | undefined;
			replace: () => void;
			revoke: () => void;
	  };

/** The link that lets a person join the workspace as a member. */
export function WorkspaceInvitation({ invitation }: { invitation: WorkspaceInvitationState }) {
	return (
		<section
			id="invite"
			className="space-y-2 rounded-lg border p-4"
			aria-label="Workspace invitation"
		>
			<h2 className="font-medium">Invite people</h2>
			{invitation.status === "loading" && <p role="status">Loading invitation…</p>}
			{invitation.status === "error" && (
				<>
					<p>We could not load the invitation.</p>
					<Button variant="outline" onClick={invitation.retry}>
						Retry invitation
					</Button>
				</>
			)}
			{invitation.status === "ready" && (
				<>
					<p className="text-sm text-muted-foreground">
						Anyone who signs in with the link can join as a member. Links expire after 30 days. If
						you remove a member, the link stops working for everyone. You can create a new link
						here.
					</p>
					<div className="flex flex-wrap gap-2">
						{invitation.copy && (
							<Button disabled={invitation.pending} onClick={invitation.copy}>
								Copy link
							</Button>
						)}
						<Button
							disabled={invitation.pending}
							variant="outline"
							data-agent-confirm={
								invitation.copy
									? "Replaces the invitation link and stops the current link for everyone."
									: "Creates a link that lets people join this workspace."
							}
							onClick={invitation.replace}
						>
							{invitation.copy ? "Replace link" : "Create invitation link"}
						</Button>
						{invitation.copy && (
							<Button
								disabled={invitation.pending}
								variant="outline"
								data-agent-confirm="Revokes the workspace invitation link for everyone."
								onClick={invitation.revoke}
							>
								Revoke link
							</Button>
						)}
					</div>
				</>
			)}
		</section>
	);
}
