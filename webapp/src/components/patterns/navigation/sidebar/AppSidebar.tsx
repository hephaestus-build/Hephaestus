import { Link, linkOptions } from "@tanstack/react-router";
import type { MouseEvent, ReactNode } from "react";

import { XIcon } from "lucide-react";
import type { WorkspaceListItem, Workspace } from "@/api/types.gen";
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

import { instanceEntries, workspaceAdminEntries } from "@/lib/commands/admin-pages";
import { memberEntries, nonMemberEntries } from "@/lib/commands/member-pages";
import type { NavigationEntry } from "@/lib/commands/navigation-entry";
import { reportsWaiting } from "@/lib/commands/reports-waiting";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { hasText } from "@/lib/text";

import { NavContextHeader } from "./NavContextHeader";
import { type EntryMark, NavEntries } from "./NavEntries";
import { WorkspaceSwitcher } from "./WorkspaceSwitcher";

export type SidebarContext = "main" | "admin";

export interface AppSidebarProps extends React.ComponentProps<typeof Sidebar> {
	/**
	 * The reader's Get started offer, at the foot of the sidebar's own column, so it never covers the
	 * page. Absent where it does not show.
	 */
	getStarted?: React.ReactNode;
	isAdmin: boolean;
	isOwner?: boolean;
	/** Product feedback that waits for an instance admin, shown in the instance sidebar. */
	waitingReports?: number;
	overviewNeedsAttention?: boolean;
	/** Lists Ask Hephaestus in the main navigation of the active workspace; the container decides from membership and setup. */
	showConversation: boolean;
	conversationUnread?: boolean;
	homeUnread?: boolean;
	showWorkspaceEmptyState?: boolean;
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
	waitingReports = 0,
	overviewNeedsAttention,
	showConversation,
	conversationUnread = false,
	homeUnread = false,
	showWorkspaceEmptyState = true,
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
		const workspaceSlug = activeWorkspace?.workspaceSlug;
		const waiting: EntryMark | undefined =
			waitingReports > 0
				? { id: "reports", label: reportsWaiting(waitingReports), count: waitingReports }
				: undefined;
		// It has no workspace switcher, so an admin without a workspace still reaches it.
		sidebarContent = (
			<NavContextHeader
				title="Back to app"
				backLink={
					hasText(workspaceSlug) ? (
						<Link to="/w/$workspaceSlug" params={{ workspaceSlug }} className="font-semibold" />
					) : (
						<Link to="/" className="font-semibold" />
					)
				}
			>
				<NavEntries
					label={PAGE_LABELS["instance-administration"]}
					entries={instanceEntries(workspaceSlug)}
					mark={waiting}
				/>
			</NavContextHeader>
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
			<WorkspaceEntries
				entries={nonMemberEntries(administrationWorkspaceSlug)}
				overviewNeedsAttention={overviewNeedsAttention}
				adminEntries={workspaceAdminEntries({
					workspaceSlug: administrationWorkspaceSlug,
					isOwner: false,
				})}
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
		const { workspaceSlug, practicesEnabled } = activeWorkspace;
		sidebarContent = (
			<WorkspaceEntries
				entries={memberEntries({ workspaceSlug, practicesEnabled, showConversation, isAdmin })}
				overviewNeedsAttention={overviewNeedsAttention}
				adminEntries={isAdmin ? workspaceAdminEntries({ workspaceSlug, isOwner }) : undefined}
				mark={conversationUnread ? { id: "ask-hephaestus", label: "new answer" } : undefined}
			/>
		);
	} else {
		sidebarContent = (
			<div hidden={!showWorkspaceEmptyState} className="group-data-[collapsible=icon]:hidden">
				<NoWorkspace headingLevel={2} creation={workspaceCreation} />
			</div>
		);
	}

	const homeLink = linkOptions({
		to: "/home",
		search: { chromeWorkspace: activeWorkspace?.workspaceSlug },
	});
	const homeEntry: NavigationEntry = {
		id: "home",
		link: homeLink,
		pages: [{ id: "home", link: homeLink }],
	};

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
				{context === "main" && administrationWorkspaceSlug === undefined && (
					<NavEntries
						label="Home"
						labelHidden
						entries={[homeEntry]}
						mark={homeUnread ? { id: "home", label: "new feedback or plans" } : undefined}
					/>
				)}

				{context !== "admin" &&
					administrationWorkspaceSlug === undefined &&
					(workspacesLoading || workspaces.length > 0 || (!isMobile && state === "collapsed")) && (
						<WorkspaceSwitcher
							loading={workspacesLoading}
							workspaces={workspaces}
							activeWorkspace={activeWorkspace}
							showEmpty={showWorkspaceEmptyState}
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
			{getStarted !== undefined && (
				<SidebarFooter onClick={handleSectionClick}>{getStarted}</SidebarFooter>
			)}
			<SidebarRail />
		</Sidebar>
	);
}

const NO_ENTRIES: readonly NavigationEntry[] = [];

function WorkspaceEntries({
	entries,
	adminEntries = NO_ENTRIES,
	overviewNeedsAttention,
	mark,
}: {
	entries: readonly NavigationEntry[];
	adminEntries?: readonly NavigationEntry[];
	overviewNeedsAttention?: boolean;
	mark?: EntryMark;
}) {
	const siblings = [...entries, ...adminEntries];
	return (
		<>
			<NavEntries label="Workspace" labelHidden entries={entries} siblings={siblings} mark={mark} />
			{adminEntries.length > 0 && (
				<>
					<SidebarSeparator className="hidden group-data-[collapsible=icon]:block" />
					<NavEntries
						label="Admin"
						entries={adminEntries}
						siblings={siblings}
						mark={
							overviewNeedsAttention === true
								? { id: "workspace-overview", label: "needs an admin" }
								: undefined
						}
					/>
				</>
			)}
		</>
	);
}
