import { Building2, Check, ChevronsUpDown, Plus } from "lucide-react";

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
import {
	SidebarMenu,
	SidebarMenuButton,
	SidebarMenuItem,
	useSidebar,
} from "@/components/ui/sidebar";
import { Skeleton } from "@/components/ui/skeleton";
import { getWorkspaceAvatarUrl } from "@/lib/provider/avatar";
import { firstNonBlank } from "@/lib/text";

function WorkspaceIdentity({
	workspace,
	compact = false,
}: {
	workspace?: WorkspaceListItem;
	compact?: boolean;
}) {
	const name =
		firstNonBlank(workspace?.displayName, workspace?.workspaceSlug) ?? "Select a workspace";
	const login = workspace?.accountLogin.trim();
	const image = workspace
		? getWorkspaceAvatarUrl(workspace.providerType ?? "GITHUB", workspace.accountLogin)
		: undefined;
	return (
		<>
			<Avatar aria-hidden size={compact ? "sm" : "default"}>
				<AvatarImage src={image ?? undefined} alt="" />
				<AvatarFallback>
					{workspace ? name.slice(0, 2).toUpperCase() : <Building2 aria-hidden />}
				</AvatarFallback>
			</Avatar>
			<div className="grid min-w-0 flex-1 text-start leading-tight wrap-anywhere group-data-[collapsible=icon]:sr-only">
				<span className="font-medium">{name}</span>
				{login !== undefined && login !== name.trim() && (
					<span className="text-xs text-muted-foreground">{login}</span>
				)}
				{workspace?.status === "SUSPENDED" && (
					<span className="text-xs text-warning">Suspended</span>
				)}
			</div>
		</>
	);
}

export function WorkspaceSwitcher({
	workspaces,
	activeWorkspace,
	onWorkspaceChange,
	onAddWorkspace,
	loading = false,
	showEmpty = true,
}: {
	workspaces: WorkspaceListItem[];
	activeWorkspace?: WorkspaceListItem;
	onWorkspaceChange?: (workspace: WorkspaceListItem) => void;
	onAddWorkspace?: () => void;
	loading?: boolean;
	showEmpty?: boolean;
}) {
	const { isMobile } = useSidebar();

	if (loading) {
		return (
			<div role="status" className="flex items-center gap-2 p-2 group-data-[collapsible=icon]:p-0">
				<span className="sr-only">Loading workspaces</span>
				<Skeleton className="size-8 rounded-full" />
				<div className="grid gap-1 group-data-[collapsible=icon]:hidden">
					<Skeleton className="h-3 w-20" />
					<Skeleton className="h-2.5 w-12" />
				</div>
			</div>
		);
	}
	if (workspaces.length === 0) {
		if (!showEmpty) {
			return null;
		}
		if (!onAddWorkspace) {
			return (
				<div role="status" className="flex items-center gap-2 p-2 text-sm text-muted-foreground">
					<Building2 className="size-4 shrink-0" aria-hidden />
					<span className="group-data-[collapsible=icon]:sr-only">No workspace</span>
				</div>
			);
		}
		return (
			<SidebarMenu>
				<SidebarMenuItem>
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
					<DropdownMenuTrigger render={<SidebarMenuButton size="lg" className="h-auto min-h-12" />}>
						<WorkspaceIdentity workspace={activeWorkspace} />
						<ChevronsUpDown className="ms-auto text-muted-foreground group-data-[collapsible=icon]:hidden" />
					</DropdownMenuTrigger>
					<DropdownMenuContent
						className="w-(--anchor-width) min-w-60"
						align="start"
						side={isMobile ? "bottom" : "right"}
						sideOffset={4}
					>
						<DropdownMenuGroup>
							<DropdownMenuLabel>Workspaces</DropdownMenuLabel>
							{/* The active workspace is still a destination from a global page such as User settings. */}
							{workspaces.map((workspace) => {
								const current = workspace.workspaceSlug === activeWorkspace?.workspaceSlug;
								return (
									<DropdownMenuItem
										key={workspace.workspaceSlug}
										label={workspace.displayName}
										aria-description={current ? "Current workspace" : undefined}
										onSelect={() => onWorkspaceChange?.(workspace)}
										className="gap-2 p-2"
									>
										<WorkspaceIdentity workspace={workspace} compact />
										{current && <Check aria-hidden className="ms-auto text-highlight" />}
									</DropdownMenuItem>
								);
							})}
						</DropdownMenuGroup>
						{onAddWorkspace && (
							<>
								<DropdownMenuSeparator />
								<DropdownMenuGroup>
									<DropdownMenuItem className="gap-2 p-2" onSelect={onAddWorkspace}>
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
