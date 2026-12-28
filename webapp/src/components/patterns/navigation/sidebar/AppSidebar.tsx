import { Link } from "@tanstack/react-router";
import type { MouseEvent, ReactNode } from "react";

import { XIcon } from "lucide-react";
import type { IntegrationCatalogEntry, WorkspaceListItem, Workspace } from "@/api/types.gen";
import { NoWorkspace, type WorkspaceCreation } from "@/components/patterns/status/NoWorkspace";
import { Button } from "@/components/ui/button";
import { SheetClose } from "@/components/ui/sheet";
import {
	Sidebar,
	SidebarContent,
	SidebarFooter,
	SidebarGroup,
	SidebarHeader,
	SidebarMenu,
	SidebarMenuItem,
	SidebarMenuSkeleton,
	SidebarRail,
	SidebarSeparator,
	useSidebar,
} from "@/components/ui/sidebar";
import {
	PROBLEM_COPY,
	type ProblemCopy,
	problemIsRetryable,
	problemKindOf,
	problemStatusOf,
} from "@/lib/problem-detail";

import { NavAdmin } from "./NavAdmin";
import { NavContextHeader } from "./NavContextHeader";
import { NavFooter } from "./NavFooter";
import { NavSuperAdmin } from "./NavSuperAdmin";
import { WorkspaceNavigation } from "./WorkspaceNavigation";
import { WorkspaceSwitcher } from "./WorkspaceSwitcher";

export type SidebarContext = "main" | "admin";

export interface AppSidebarProps extends React.ComponentProps<typeof Sidebar> {
	/**
	 * The reader's Get started offer, above the footer's links: in the sidebar's own column, so it
	 * never covers the page. Absent where it does not show.
	 */
	getStarted?: React.ReactNode;
	isAdmin: boolean;
	isOwner?: boolean;
	isAppAdmin: boolean;
	waitingReports?: number;
	/** Lists Ask Hephaestus in the main navigation of the active workspace; the container decides from membership and setup. */
	showConversation: boolean;
	conversationUnread?: boolean;
	integrationKinds: readonly IntegrationCatalogEntry["kind"][];
	context: SidebarContext;
	workspaces: WorkspaceListItem[];
	activeWorkspace?: WorkspaceListItem;
	/** Verified server metadata for instance administration, never an entry in the membership switcher. */
	/** The verified target identity remains even while its metadata is pending or refused. */
	administrationWorkspaceSlug?: string;
	administrationWorkspace?: Pick<Workspace, "displayName" | "providerType">;
	/** Why the administration workspace's details did not load, and how to read them again. Read only without those details. */
	administrationWorkspaceError?: { error: unknown; onRetry: () => void; pending: boolean };
	onWorkspaceChange?: (workspace: WorkspaceListItem) => void;
	onAddWorkspace?: () => void;
	workspacesLoading?: boolean;
	/** Whether this person may create a workspace; undefined while the creation policy loads. */
	workspaceCreation?: WorkspaceCreation;
}

export function AppSidebar({
	isAdmin,
	isOwner = false,
	isAppAdmin,
	waitingReports,
	showConversation,
	conversationUnread = false,
	integrationKinds,
	context,
	workspaces,
	activeWorkspace,
	administrationWorkspace,
	administrationWorkspaceSlug,
	administrationWorkspaceError,
	onWorkspaceChange,
	onAddWorkspace,
	workspacesLoading = false,
	workspaceCreation,
	onClick,
	getStarted,
	...props
}: AppSidebarProps) {
	const { isMobile, setOpenMobile, state } = useSidebar();
	const handleSectionClick = (event: MouseEvent<HTMLDivElement>) => {
		onClick?.(event);
		if (isMobile && event.target instanceof Element && event.target.closest("a")) {
			setOpenMobile(false);
		}
	};
	let contextHeader: ReactNode = null;
	let sidebarContent: ReactNode;
	if (administrationWorkspaceSlug !== undefined) {
		contextHeader = (
			<NavContextHeader
				title="Workspace administration"
				backLink={
					<Link
						to="/admin/workspaces"
						aria-label="Workspace administration: back to instance workspaces"
					/>
				}
			/>
		);
	}

	if (context === "admin") {
		sidebarContent = (
			<NavSuperAdmin
				waitingReports={waitingReports}
				workspaceSlug={activeWorkspace?.workspaceSlug}
			/>
		);
	} else if (administrationWorkspace && administrationWorkspaceSlug !== undefined) {
		contextHeader = (
			<NavContextHeader
				title={`${administrationWorkspace.displayName} administration`}
				backLink={
					<Link
						to="/admin/workspaces"
						aria-label={`${administrationWorkspace.displayName} administration: back to instance workspaces`}
					/>
				}
			/>
		);
		sidebarContent = (
			<NavAdmin
				workspaceSlug={administrationWorkspaceSlug}
				integrationKinds={integrationKinds}
				scmProviderType={
					administrationWorkspace.providerType === "GITLAB" ||
					administrationWorkspace.providerType === "GITHUB"
						? administrationWorkspace.providerType
						: null
				}
			/>
		);
	} else if (!workspacesLoading && administrationWorkspaceError !== undefined) {
		// The page reads the same workspace and announces the failure as an alert. The sidebar only
		// says why its links are missing, so the reader does not hear the failure twice.
		const { error, onRetry, pending } = administrationWorkspaceError;
		const copy: ProblemCopy = PROBLEM_COPY[problemKindOf(problemStatusOf(error))];
		sidebarContent = (
			<SidebarGroup className="gap-2 px-4 group-data-[collapsible=icon]:hidden">
				<p className="text-sm text-muted-foreground">
					{copy.retitle?.("the workspace details") ?? "We could not load the workspace details"}
				</p>
				{problemIsRetryable(error) && (
					<div>
						<Button variant="outline" size="xs" pending={pending} onClick={onRetry}>
							{pending ? "Retrying…" : "Retry"}
						</Button>
					</div>
				)}
			</SidebarGroup>
		);
	} else if (workspacesLoading || administrationWorkspaceSlug !== undefined) {
		// Also an administration target whose details have neither arrived nor failed: still loading.
		sidebarContent = (
			<SidebarGroup>
				<SidebarMenu>
					{Array.from({ length: 5 }).map((_, index) => (
						<SidebarMenuItem key={index}>
							<SidebarMenuSkeleton showIcon />
						</SidebarMenuItem>
					))}
				</SidebarMenu>
			</SidebarGroup>
		);
	} else if (activeWorkspace) {
		sidebarContent = (
			<>
				<WorkspaceNavigation
					workspaceSlug={activeWorkspace.workspaceSlug}
					practicesEnabled={activeWorkspace.practicesEnabled}
					showConversation={showConversation}
					conversationUnread={conversationUnread}
				/>
				{isAdmin && (
					<>
						<SidebarSeparator className="hidden group-data-[collapsible=icon]:block" />
						<NavAdmin
							isOwner={isOwner}
							workspaceSlug={activeWorkspace.workspaceSlug}
							integrationKinds={integrationKinds}
							scmProviderType={
								activeWorkspace.providerType === "GITLAB" ||
								activeWorkspace.providerType === "GITHUB"
									? activeWorkspace.providerType
									: null
							}
						/>
					</>
				)}
			</>
		);
	} else {
		sidebarContent = (
			<div className="group-data-[collapsible=icon]:hidden">
				<NoWorkspace headingLevel={2} creation={workspaceCreation} />
			</div>
		);
	}

	return (
		<Sidebar collapsible={context === "main" ? "icon" : "offcanvas"} {...props}>
			<SidebarHeader onClick={handleSectionClick}>
				{isMobile && (
					<SheetClose
						render={
							<Button
								className="ms-auto"
								variant="ghost"
								size="icon-sm"
								aria-label="Close navigation"
							/>
						}
					>
						<XIcon aria-hidden />
					</SheetClose>
				)}
				{context !== "admin" &&
					administrationWorkspaceSlug === undefined &&
					(workspacesLoading || workspaces.length > 0 || (!isMobile && state === "collapsed")) && (
						<WorkspaceSwitcher
							loading={workspacesLoading}
							workspaces={workspaces}
							activeWorkspace={activeWorkspace}
							onWorkspaceChange={onWorkspaceChange}
							onAddWorkspace={
								workspaces.length > 0 || workspaceCreation === "allowed"
									? onAddWorkspace
									: undefined
							}
						/>
					)}
				{contextHeader}
			</SidebarHeader>
			<SidebarContent onClick={handleSectionClick}>{sidebarContent}</SidebarContent>
			<SidebarFooter onClick={handleSectionClick}>
				{getStarted}
				<NavFooter
					isAppAdmin={isAppAdmin && context !== "admin"}
					waitingReports={waitingReports}
					workspaceSlug={activeWorkspace?.workspaceSlug}
				/>
			</SidebarFooter>
			<SidebarRail />
		</Sidebar>
	);
}
