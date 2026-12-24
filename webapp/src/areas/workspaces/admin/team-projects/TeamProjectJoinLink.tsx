import { CopyIcon } from "lucide-react";
import { useId } from "react";

import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { useFocusOnLeave } from "@/components/common/use-focus-on-leave";
import { Button } from "@/components/ui/button";
import { Field, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Skeleton } from "@/components/ui/skeleton";
import { formatDate } from "@/lib/dates";

export type TeamProjectJoinLinkState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| { status: "none" }
	| {
			status: "ready";
			url: string;
			expiresAt: Date;
			/** The member list comes from GitHub or GitLab, so the link lets no one else in. */
			onlyCurrentMembersCanJoin: boolean;
	  };

export interface TeamProjectJoinLinkProps {
	teamName: string;
	state: TeamProjectJoinLinkState;
	onCreate: () => void;
	onCopy: (url: string) => void;
	/** Asks before the link stops working; see `RevokeTeamProjectJoinLinkDialog`. */
	onRevoke: () => void;
	/** The team mentor is off, so nobody can join: an admin can revoke the link, but not create or copy one. */
	mentorOff?: boolean;
	/** A new link or a revoke is in flight. */
	pending?: boolean;
}

/** The one join link of a team project: an admin creates it, copies it to send, and revokes it. */
export function TeamProjectJoinLink({ teamName, state, ...actions }: TeamProjectJoinLinkProps) {
	const headingId = useId();
	return (
		// The link lets a person into the team, so page tools neither read nor change it (ADR 0170 decision 4).
		<section
			aria-label={`Join link of Team ${teamName}`}
			aria-busy={state.status === "loading"}
			className="flex flex-col gap-2"
			data-agent-hidden
		>
			<h3 id={headingId} tabIndex={-1} className="text-sm font-medium focus-visible:outline-hidden">
				Join link
			</h3>
			<JoinLinkBody headingId={headingId} teamName={teamName} state={state} {...actions} />
		</section>
	);
}

function JoinLinkBody({
	headingId,
	teamName,
	state,
	onCreate,
	onCopy,
	onRevoke,
	mentorOff = false,
	pending = false,
}: TeamProjectJoinLinkProps & { headingId: string }) {
	const keepFocusOnHeading = useFocusOnLeave(headingId);
	switch (state.status) {
		case "loading": {
			return <Skeleton className="h-9 w-full" />;
		}
		case "error": {
			return (
				<QueryErrorAlert
					error={state.error}
					title="The join link could not load"
					retryRef={keepFocusOnHeading}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			);
		}
		case "none": {
			if (mentorOff) {
				return <p className="text-sm text-muted-foreground">No join link.</p>;
			}
			return (
				<>
					<p className="text-sm text-muted-foreground">
						No join link. Create one, so people can join this team by themselves.
					</p>
					<Button
						ref={keepFocusOnHeading}
						variant="outline"
						size="sm"
						className="w-fit"
						pending={pending}
						aria-label={`Create join link for Team ${teamName}`}
						onClick={onCreate}
					>
						Create join link
					</Button>
				</>
			);
		}
		case "ready": {
			const revokeButton = (
				<Button
					ref={keepFocusOnHeading}
					variant="ghost"
					size="sm"
					className="w-fit"
					pending={pending}
					aria-label={`Revoke link of Team ${teamName}`}
					onClick={onRevoke}
				>
					Revoke link
				</Button>
			);
			if (mentorOff) {
				return (
					<>
						<p className="text-sm text-muted-foreground">
							Nobody can join with this link while the team mentor is off. If you turn it on again
							before {formatDate(state.expiresAt)}, the link works again.
						</p>
						{revokeButton}
					</>
				);
			}
			return (
				<>
					<Field>
						<FieldLabel className="sr-only">Join link</FieldLabel>
						<Input
							ref={keepFocusOnHeading}
							readOnly
							value={state.url}
							onFocus={(event) => event.currentTarget.select()}
						/>
						<FieldDescription>
							Stops working on {formatDate(state.expiresAt)}.{" "}
							{state.onlyCurrentMembersCanJoin
								? "Only current members of this workspace can join with it."
								: "A person who joins with it also becomes a member of this workspace."}
						</FieldDescription>
					</Field>
					<div className="flex flex-wrap gap-2">
						<Button
							ref={keepFocusOnHeading}
							variant="outline"
							size="sm"
							aria-label={`Copy link of Team ${teamName}`}
							onClick={() => onCopy(state.url)}
						>
							<CopyIcon data-icon="inline-start" />
							Copy link
						</Button>
						{revokeButton}
					</div>
				</>
			);
		}
	}
}
