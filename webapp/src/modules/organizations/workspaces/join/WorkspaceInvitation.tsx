import { useRef, useState } from "react";

import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { Button } from "@/components/ui/button";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";

type InvitationChange = "replace" | "revoke";

export type WorkspaceInvitationState =
	| { status: "loading" }
	| { status: "error"; retry: () => void }
	| {
			status: "ready";
			/** What runs now. `read` checks the link again, so nobody copies an old one. */
			pending?: InvitationChange | "read" | undefined;
			/** Absent while no link exists. */
			copy?: (() => void) | undefined;
			replace: () => void;
			revoke: () => void;
	  };

const CONFIRMATIONS = {
	replace: {
		title: "Replace the invitation link?",
		description:
			"The current link stops working for everyone. People who have not joined yet need the new link.",
		confirmLabel: "Replace link",
	},
	revoke: {
		title: "Revoke the invitation link?",
		description:
			"The link stops working for everyone. Members stay in the workspace. You can create a new link later.",
		confirmLabel: "Revoke link",
	},
} satisfies Record<InvitationChange, object>;

/** The link that lets a person join the workspace as a member. */
export function WorkspaceInvitation({ invitation }: { invitation: WorkspaceInvitationState }) {
	const [confirming, setConfirming] = useState<InvitationChange | null>(null);
	const headingRef = useRef<HTMLHeadingElement>(null);
	const focusHeadingOnLeave = useFocusOnLeave(headingRef);
	return (
		<section
			id="invite"
			className="space-y-2 rounded-lg border p-4"
			aria-label="Workspace invitation"
		>
			<h2 ref={headingRef} tabIndex={-1} className="font-medium">
				Invite people
			</h2>
			{invitation.status === "loading" && <p role="status">Loading invitation…</p>}
			{invitation.status === "error" && (
				<>
					<p>Couldn’t load the invitation link.</p>
					<Button ref={focusHeadingOnLeave} variant="outline" onClick={invitation.retry}>
						Retry
					</Button>
				</>
			)}
			{invitation.status === "ready" && (
				<>
					<p className="text-sm text-muted-foreground">
						Anyone who signs in with this link can join as a member. The link expires after 30 days.
						Removing a member invalidates the link for everyone. You can create a new link here.
					</p>
					<div className="flex flex-wrap gap-2">
						{invitation.copy && (
							<Button
								disabled={invitation.pending !== undefined}
								focusableWhenDisabled
								onClick={invitation.copy}
							>
								Copy link
							</Button>
						)}
						<Button
							pending={invitation.pending === "replace"}
							disabled={invitation.pending !== undefined}
							focusableWhenDisabled
							variant="outline"
							data-agent-confirm={
								invitation.copy
									? "The current link will stop working for everyone."
									: "Creates a link that lets people join this workspace."
							}
							onClick={invitation.copy ? () => setConfirming("replace") : invitation.replace}
						>
							{replaceLabel(invitation)}
						</Button>
						{invitation.copy && (
							<Button
								ref={focusHeadingOnLeave}
								pending={invitation.pending === "revoke"}
								disabled={invitation.pending !== undefined}
								focusableWhenDisabled
								variant="outline"
								data-agent-confirm="Revokes the workspace invitation link for everyone."
								onClick={() => setConfirming("revoke")}
							>
								{invitation.pending === "revoke" ? "Revoking…" : "Revoke link"}
							</Button>
						)}
					</div>
					<ConfirmDialog
						subject={confirming}
						title={(change) => CONFIRMATIONS[change].title}
						description={(change) => CONFIRMATIONS[change].description}
						confirmLabel={(change) => CONFIRMATIONS[change].confirmLabel}
						onConfirm={(change) => invitation[change]()}
						onClose={() => setConfirming(null)}
					/>
				</>
			)}
		</section>
	);
}

function replaceLabel({ copy, pending }: Extract<WorkspaceInvitationState, { status: "ready" }>) {
	if (pending === "replace") {
		return copy ? "Replacing…" : "Creating…";
	}
	return copy ? "Replace link" : "Create invitation link";
}
