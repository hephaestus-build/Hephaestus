import { Check, ChevronsUpDown, Plus } from "lucide-react";
import { LoadingRegion } from "@/components/ui/loading-region";

import { cn } from "cn";
import type { ComponentType } from "react";
import type { WorkspaceListItem } from "@/api/types.gen";
import { WorkspaceIcon } from "@/components/icons/concept-icons";
import { Avatar, AvatarFallback, AvatarImage } from "@/components/ui/avatar";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuGroup,
	DropdownMenuItem,
	DropdownMenuLabel,
	DropdownMenuSeparator,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { SidebarMenu, SidebarMenuButton, SidebarMenuItem } from "@/components/ui/sidebar";
import { Skeleton } from "@/components/ui/skeleton";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { firstNonBlank } from "@/lib/text";
import { OPENS_WORKSPACE } from "@/modules/platform/navigation/shared/open-confirmation";

export type WorkspaceAccount = ComponentType<{
	name: string;
	provider?: string;
	className?: string;
}>;

function WorkspaceIdentity({
	Account,
	workspace,
	inList = false,
}: {
	workspace?: WorkspaceListItem;
	Account?: WorkspaceAccount;
	/**
	 * In the list, the organization tells two workspaces of one name apart. The list is inside the
	 * sidebar, so it must not take the rule that hides the name in a folded one.
	 */
	inList?: boolean;
}) {
	const name =
		firstNonBlank(workspace?.displayName, workspace?.workspaceSlug) ?? "Select a workspace";
	const login = workspace?.accountLogin?.trim();
	const onlySite = workspace?.sites.length === 1 ? workspace.sites[0] : undefined;
	const site = isAvailableReference(onlySite) ? onlySite : undefined;
	const suspended = workspace?.status === "SUSPENDED";
	return (
		<>
			{/* Square, as an organization is: the round pictures are people. */}
			<Avatar aria-hidden size="sm" shape="square">
				<AvatarImage src={site?.avatarUrl ?? undefined} alt="" />
				<AvatarFallback>
					{workspace ? name.slice(0, 2).toUpperCase() : <WorkspaceIcon aria-hidden />}
				</AvatarFallback>
			</Avatar>
			<span
				className={cn(
					"grid min-w-0 flex-1 text-start wrap-anywhere",
					!inList && "group-data-[collapsible=icon]:sr-only",
				)}
			>
				<span className={cn("font-medium", !inList && (suspended ? "truncate" : "line-clamp-2"))}>
					{name}
				</span>
				{inList &&
					login !== undefined &&
					login !== "" &&
					login !== name.trim() &&
					(Account ? (
						<Account
							provider={site?.origin.provider}
							name={login}
							className="text-xs text-muted-foreground"
						/>
					) : (
						<span className="text-xs text-muted-foreground">{login}</span>
					))}
				{suspended && <span className="text-xs leading-4 text-warning">Suspended</span>}
			</span>
		</>
	);
}

/**
 * The workspace that the person is in, at the top of the sidebar, with a menu of their other workspaces.
 *
 * **Use it** once, in the workspace sidebar. On an account page, the same menu returns to the current workspace.
 * **Not for** a choice of a workspace in a form or a table: use `Select`.
 *
 * In the menu, a second line shows the organization's login when it differs from the name, so two
 * workspaces of one name stay apart. A folded sidebar shows the picture alone and keeps the name for a
 * screen reader. `loading` holds the place with a skeleton. `onAddWorkspace` adds the entry that creates one.
 */
export function WorkspaceSwitcher({
	Account,
	workspaces,
	activeWorkspace,
	onWorkspaceChange,
	onAddWorkspace,
	loading = false,
}: {
	workspaces: WorkspaceListItem[];
	Account?: WorkspaceAccount;
	activeWorkspace?: WorkspaceListItem;
	onWorkspaceChange?: (workspace: WorkspaceListItem) => void;
	onAddWorkspace?: () => void;
	loading?: boolean;
}) {
	if (loading) {
		return (
			<LoadingRegion label="Loading workspaces">
				<div className="flex h-10 items-center gap-2 px-1 pointer-coarse:h-11">
					<Skeleton className="size-6 shrink-0 rounded-md" />
					<Skeleton className="h-3 w-24 group-data-[collapsible=icon]:hidden" />
				</div>
			</LoadingRegion>
		);
	}
	if (workspaces.length === 0) {
		if (!onAddWorkspace) {
			return (
				<div
					role="status"
					className="flex h-10 items-center gap-2 px-2 text-sm text-muted-foreground pointer-coarse:h-11"
				>
					<WorkspaceIcon className="size-4 shrink-0" aria-hidden />
					<span className="group-data-[collapsible=icon]:sr-only">No workspace</span>
				</div>
			);
		}
		return (
			<SidebarMenu>
				<SidebarMenuItem className="flex min-h-10 items-center pointer-coarse:min-h-11">
					<SidebarMenuButton onClick={onAddWorkspace} tooltip="Create workspace">
						<Plus aria-hidden />
						<span>Create workspace</span>
					</SidebarMenuButton>
				</SidebarMenuItem>
			</SidebarMenu>
		);
	}
	return (
		<SidebarMenu>
			<SidebarMenuItem>
				<DropdownMenu>
					<DropdownMenuTrigger
						render={
							<SidebarMenuButton
								size="lg"
								tooltip={activeWorkspace?.displayName ?? "Select a workspace"}
							/>
						}
					>
						<WorkspaceIdentity workspace={activeWorkspace} />
						<ChevronsUpDown className="ms-auto text-muted-foreground group-data-[collapsible=icon]:hidden" />
					</DropdownMenuTrigger>
					<DropdownMenuContent className="w-(--anchor-width) min-w-60" align="start" sideOffset={4}>
						<DropdownMenuGroup>
							<DropdownMenuLabel>Workspaces</DropdownMenuLabel>
							{/* The active workspace is still a destination from a global page such as instance administration. */}
							{workspaces.map((workspace) => {
								const current = workspace.workspaceSlug === activeWorkspace?.workspaceSlug;
								return (
									<DropdownMenuItem
										key={workspace.workspaceSlug}
										label={workspace.displayName}
										aria-description={current ? "Current workspace" : undefined}
										data-agent-confirm={OPENS_WORKSPACE}
										onSelect={() => onWorkspaceChange?.(workspace)}
										className="py-1.5"
									>
										<WorkspaceIdentity Account={Account} workspace={workspace} inList />
										{current && <Check aria-hidden className="ms-auto text-highlight" />}
									</DropdownMenuItem>
								);
							})}
						</DropdownMenuGroup>
						{onAddWorkspace && (
							<>
								<DropdownMenuSeparator />
								<DropdownMenuGroup>
									<DropdownMenuItem onSelect={onAddWorkspace}>
										<Plus aria-hidden />
										Create workspace
									</DropdownMenuItem>
								</DropdownMenuGroup>
							</>
						)}
					</DropdownMenuContent>
				</DropdownMenu>
			</SidebarMenuItem>
		</SidebarMenu>
	);
}
