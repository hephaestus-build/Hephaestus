import { MoreHorizontal, UserMinus, UserPlus } from "lucide-react";
import { useRef } from "react";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuGroup,
	DropdownMenuItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { Select, SelectContent, SelectTrigger, SelectValue } from "@/components/ui/select";
import type { LoadState } from "@/lib/panel-state";
import {
	hasMinimumWorkspaceRole,
	isWorkspaceRole,
	type WorkspaceRole,
	workspaceRoleLabel,
} from "@/modules/organizations/workspaces/shared/workspace-roles";
import { PendingMembers, useMemberPending } from "./pending-members";
import type { MemberAccessRow } from "./workspace-members";

export interface MemberControls {
	/**
	 * Present for an admin, who can give a member another workspace role. `trigger` is the row's Role
	 * menu, where focus returns after a confirmation that the change asks for.
	 */
	onRoleChange?: (member: MemberAccessRow, role: WorkspaceRole, trigger: HTMLElement) => void;
	/**
	 * The roles the reader may give and take. Only an owner manages owners, so for an admin an
	 * owner's row is read-only and Owner is not offered.
	 */
	assignableRoles?: readonly WorkspaceRole[];
	/** Only a connected roster can set roles at the next sync. */
	hasRoster?: boolean;
	/**
	 * Present for an admin. Lets the roster set a role that someone set in Hephaestus; the role
	 * changes at the next sync.
	 */
	onFollowProvider?: (member: MemberAccessRow) => void;
	/** The member whose role is about to follow the roster; only that member's action waits. */
	pendingFollowAccountId?: string;
	/**
	 * Present for a reader who may remove members. The server lets the reader remove exactly the
	 * members whose role they may manage (`assignableRoles`). `trigger` is the row's Actions menu,
	 * where focus returns after the confirmation.
	 */
	onRemove?: (member: MemberAccessRow, trigger: HTMLElement) => void;
	/** Members with a pending role change or removal. Only their rows wait. */
	pendingAccountIds?: ReadonlySet<string>;
	/** Adds back a member who left, with the role they had. Offered on the rows the reader manages. */
	onAddBack?: (member: MemberAccessRow, trigger: HTMLElement) => void;
	/** The reader's own account. Their own row offers no removal: leaving locks them out of this page. */
	readerAccountId?: string;
}

interface MemberRoleSelectProps {
	member: MemberAccessRow;
	role: WorkspaceRole;
	items: { value: WorkspaceRole; label: string }[];
	onRoleChange: NonNullable<MemberControls["onRoleChange"]>;
}

function MemberRoleSelect({ member, role, items, onRoleChange }: MemberRoleSelectProps) {
	const trigger = useRef<HTMLButtonElement>(null);
	// A role change must not race the member's removal.
	const pending = useMemberPending(member.membership.account.id);
	return (
		<Select
			value={role}
			items={items}
			disabled={pending}
			onValueChange={(next) => {
				if (next !== null && next !== role && trigger.current !== null) {
					onRoleChange(member, next, trigger.current);
				}
			}}
		>
			<SelectTrigger
				ref={trigger}
				size="sm"
				pending={pending}
				aria-label={`Role of ${member.name}`}
				// A role is a grant: ADR 0170 decision 4 keeps it from page tools.
				data-agent-hidden
			>
				<SelectValue />
			</SelectTrigger>
			<SelectContent aria-label={`Role of ${member.name}`} />
		</Select>
	);
}

interface RoleSourceNoteProps {
	member: MemberAccessRow;
	onFollowProvider?: (member: MemberAccessRow) => void;
	pending: boolean;
}

/** Who set a member's role, and for a role set in Hephaestus, the way back to the roster role. */
function RoleSourceNote({ member, onFollowProvider, pending }: RoleSourceNoteProps) {
	const { role, roleSource } = member.membership;
	if (roleSource === "PROVIDER") {
		return <p className="text-xs text-muted-foreground">From the connected roster</p>;
	}
	return (
		<div className="flex flex-wrap items-center gap-x-2 text-xs text-muted-foreground">
			<span>Set in Hephaestus</span>
			{onFollowProvider && !hasMinimumWorkspaceRole(role, "OWNER") && (
				<Button
					pending={pending}
					variant="link"
					size="inline"
					aria-label={`Use roster role for ${member.name}`}
					// A role is a grant: ADR 0170 decision 4 keeps it from page tools.
					data-agent-hidden
					onClick={() => onFollowProvider(member)}
				>
					Use roster role
				</Button>
			)}
		</div>
	);
}

export function roleOptions(roles: readonly WorkspaceRole[]) {
	return roles.map((role) => ({ value: role, label: workspaceRoleLabel(role) }));
}

type MemberRoleProps = Pick<
	MemberControls,
	"onRoleChange" | "hasRoster" | "onFollowProvider" | "pendingFollowAccountId"
> & {
	member: MemberAccessRow;
	assignableRoles: readonly WorkspaceRole[];
};
export function MemberRole({
	items,
	member,
	assignableRoles,
	onRoleChange,
	hasRoster,
	onFollowProvider,
	pendingFollowAccountId,
}: MemberRoleProps & { items: MemberRoleSelectProps["items"] }) {
	const { account, role } = member.membership;
	const manages =
		onRoleChange !== undefined && isWorkspaceRole(role) && assignableRoles.includes(role);
	return (
		<div className="space-y-1">
			{manages ? (
				<MemberRoleSelect member={member} role={role} items={items} onRoleChange={onRoleChange} />
			) : (
				workspaceRoleLabel(role)
			)}
			{hasRoster === true && (
				<RoleSourceNote
					member={member}
					onFollowProvider={manages ? onFollowProvider : undefined}
					pending={pendingFollowAccountId === account.id}
				/>
			)}
		</div>
	);
}

export function WorkspaceMemberAccess({
	state,
	member,
	pendingAccountIds,
	...controls
}: MemberControls & {
	assignableRoles: readonly WorkspaceRole[];
	member?: MemberAccessRow;
	state: LoadState;
}) {
	if (state.status === "ready" && !member) {
		return null;
	}
	return (
		<section aria-label="Workspace access" className="space-y-2" data-agent-hidden>
			<h2 className="font-semibold">Workspace access</h2>
			{state.status === "loading" && <p role="status">Loading workspace access…</p>}
			{state.status === "error" && (
				<QueryErrorAlert title="Couldn’t load workspace access" {...state} />
			)}
			{state.status === "ready" && member && (
				<PendingMembers value={pendingAccountIds}>
					<div className="flex items-center gap-2">
						<MemberRole
							member={member}
							items={roleOptions(controls.assignableRoles)}
							{...controls}
						/>
						<MemberActions member={member} {...controls} />
					</div>
				</PendingMembers>
			)}
		</section>
	);
}

type MemberActionsProps = Pick<MemberControls, "readerAccountId" | "onRemove" | "onAddBack"> & {
	assignableRoles: readonly WorkspaceRole[];
	member: MemberAccessRow;
};

/**
 * Remove for a current member, Add back for one who left. While the change is out, the trigger is a
 * pending button: it does not open, and it stays focusable, so the confirmation dialog can return
 * focus to it. A natively disabled button would drop focus to the page.
 */
export function MemberActions({
	member,
	onRemove,
	onAddBack,
	readerAccountId,
	assignableRoles,
}: MemberActionsProps) {
	const trigger = useRef<HTMLButtonElement>(null);
	const pending = useMemberPending(member.membership.account.id);
	const left = member.membership.leftAt !== null;
	const act = left ? onAddBack : onRemove;
	const { role } = member.membership;
	if (
		act === undefined ||
		!isWorkspaceRole(role) ||
		!assignableRoles.includes(role) ||
		member.membership.account.id === readerAccountId
	) {
		return null;
	}
	return (
		<DropdownMenu>
			<DropdownMenuTrigger
				ref={trigger}
				aria-busy={pending || undefined}
				render={
					<Button
						pending={pending}
						variant="ghost"
						size="icon-xs"
						aria-label={`Actions for ${member.name}`}
					/>
				}
			>
				<MoreHorizontal className="size-4" />
			</DropdownMenuTrigger>
			<DropdownMenuContent align="end">
				<DropdownMenuGroup>
					<DropdownMenuItem
						variant={left ? "default" : "destructive"}
						onSelect={() => {
							if (trigger.current !== null) {
								act(member, trigger.current);
							}
						}}
					>
						{left ? <UserPlus className="size-4" /> : <UserMinus className="size-4" />}
						{left ? "Add back to workspace" : "Remove from workspace"}
					</DropdownMenuItem>
				</DropdownMenuGroup>
			</DropdownMenuContent>
		</DropdownMenu>
	);
}
