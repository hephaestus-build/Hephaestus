import { Building2, Check, ChevronsUpDown, Plus } from "lucide-react";

import { cn } from "cn";
import type { WorkspaceListItem } from "@/api/types.gen";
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
import { getWorkspaceAvatarUrl } from "@/lib/provider/avatar";
import { firstNonBlank } from "@/lib/text";

function WorkspaceIdentity({
	workspace,
	withLogin = false,
}: {
	workspace?: WorkspaceListItem;
	/** Where several workspaces are side by side, the organization tells two of one name apart. */
	withLogin?: boolean;
}) {
	const name =
		firstNonBlank(workspace?.displayName, workspace?.workspaceSlug) ?? "Select a workspace";
	const login = workspace?.accountLogin.trim();
	const image = workspace
		? getWorkspaceAvatarUrl(workspace.providerType ?? "GITHUB", workspace.accountLogin)
		: undefined;
	const suspended = workspace?.status === "SUSPENDED";
	return (
		<>
			{/* Square, as an organization is: the round pictures are people. */}
			<Avatar aria-hidden size="sm" shape="square">
				<AvatarImage src={image ?? undefined} alt="" />
				<AvatarFallback>
					{workspace ? name.slice(0, 2).toUpperCase() : <Building2 aria-hidden />}
				</AvatarFallback>
			</Avatar>
			<span className="grid min-w-0 flex-1 text-start leading-4.5 wrap-anywhere group-data-[collapsible=icon]:sr-only">
				<span
					className={cn("font-medium", !withLogin && (suspended ? "truncate" : "line-clamp-2"))}
				>
					{name}
				</span>
				{withLogin && login !== undefined && login !== name.trim() && (
					<span className="text-xs text-muted-foreground">{login}</span>
				)}
				{suspended && <span className="text-xs leading-4 text-warning">Suspended</span>}
			</span>
		</>
	);
}

export function WorkspaceSwitcher({
	workspaces,
	activeWorkspace,
	onWorkspaceChange,
	onAddWorkspace,
	loading = false,
}: {
	workspaces: WorkspaceListItem[];
	activeWorkspace?: WorkspaceListItem;
	onWorkspaceChange?: (workspace: WorkspaceListItem) => void;
	onAddWorkspace?: () => void;
	loading?: boolean;
}) {
	if (loading) {
		return (
			<div role="status" className="flex h-10 items-center gap-2 px-1 pointer-coarse:h-11">
				<span className="sr-only">Loading workspaces</span>
				<Skeleton className="size-6 shrink-0 rounded-md" />
				<Skeleton className="h-3 w-24 group-data-[collapsible=icon]:hidden" />
			</div>
		);
	}
	if (workspaces.length === 0) {
		if (!onAddWorkspace) {
			return (
				<div
					role="status"
					className="flex h-10 items-center gap-2 px-2 text-sm text-muted-foreground pointer-coarse:h-11"
				>
					<Building2 className="size-4 shrink-0" aria-hidden />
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
					<DropdownMenuContent
						size="lg"
						className="w-(--anchor-width) min-w-60"
						align="start"
						sideOffset={4}
					>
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
										onSelect={() => onWorkspaceChange?.(workspace)}
										className="py-1.5"
									>
										<WorkspaceIdentity workspace={workspace} withLogin />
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
