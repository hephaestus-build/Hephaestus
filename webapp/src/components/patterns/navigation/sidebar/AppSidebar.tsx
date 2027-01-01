import { Link, linkOptions } from "@tanstack/react-router";
import { type MouseEvent, type ReactNode, useEffect, useRef } from "react";

import type { WorkspaceListItem, Workspace } from "@/api/types.gen";
import type { WorkspaceCreation } from "@/components/patterns/status/NoWorkspace";
import { Button } from "@/components/ui/button";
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
	useSidebar,
} from "@/components/ui/sidebar";
import {
	PROBLEM_COPY,
	type ProblemCopy,
	problemIsRetryable,
	problemKindOf,
	problemStatusOf,
} from "@/lib/problem-detail";

import { OPENS_WORKSPACE } from "@/lib/agent-confirm";
import { workspaceAdminEntries } from "@/lib/commands/admin-pages";
import { memberEntries, nonMemberEntries } from "@/lib/commands/member-pages";
import type { NavigationEntry } from "@/lib/commands/navigation-entry";
import { GET_STARTED_ID, getStartedHeading } from "@/lib/get-started-id";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { hasText } from "@/lib/text";

import { NavContextHeader } from "./NavContextHeader";
import { type EntryMark, NavEntries } from "./NavEntries";
import { SidebarBrand, type SidebarBrandProps } from "./SidebarBrand";
import { WorkspaceSwitcher, type WorkspaceAccount } from "./WorkspaceSwitcher";

export interface AppSidebarProps extends React.ComponentProps<typeof Sidebar> {
	/** The mark, the name, and the controls beside them: the same on every page. */
	brand: SidebarBrandProps;
	/** What a new member does next, above the foot. */
	getStarted?: ReactNode;
	/** The person's row at the foot, with their menu. */
	account: ReactNode;
	/** The entries of instance administration, in place of the workspace's. The way back replaces the switcher. */
	area?: ReactNode;
	areaTitle?: string;
	isAdmin: boolean;
	isOwner?: boolean;
	/** Lists Ask Hephaestus in the main navigation of the active workspace; the container decides from membership and setup. */
	showConversation: boolean;
	/** The member chose No AI, so Mentoring opens on Feedback. */
	choseNoAi?: boolean;
	conversationUnread?: boolean;
	workspaces: WorkspaceListItem[];
	workspaceAccount?: WorkspaceAccount;
	activeWorkspace?: WorkspaceListItem;
	/** Verified server metadata for instance administration, never an entry in the membership switcher. */
	/** The verified target identity remains even while its metadata is pending or refused. */
	administrationWorkspaceSlug?: string;
	administrationWorkspace?: Pick<Workspace, "displayName">;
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
	showConversation,
	choseNoAi,
	conversationUnread = false,
	workspaces,
	workspaceAccount,
	activeWorkspace,
	administrationWorkspace,
	administrationWorkspaceSlug,
	administrationWorkspaceError,
	onWorkspaceChange,
	onAddWorkspace,
	workspacesLoading = false,
	workspaceCreation,
	onClick,
	brand,
	getStarted,
	account,
	area,
	areaTitle = PAGE_LABELS["instance-administration"],
	...props
}: AppSidebarProps) {
	const { isMobile, openMobile, setOpenMobile } = useSidebar();
	const choseGetStarted = useRef(false);
	useEffect(() => {
		if (openMobile) {
			choseGetStarted.current = false;
		}
	}, [openMobile]);
	const handleSectionClick = (event: MouseEvent<HTMLDivElement>) => {
		onClick?.(event);
		const link = event.target instanceof Element ? event.target.closest("a") : null;
		if (isMobile && link) {
			choseGetStarted.current = link.hash === `#${GET_STARTED_ID}`;
			setOpenMobile(false);
		}
	};
	let contextHeader: ReactNode = null;
	// Without a workspace it stays empty: the switcher says so, and the page has the next step.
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

	if (area !== undefined) {
		const workspaceSlug = activeWorkspace?.workspaceSlug;
		contextHeader = (
			<NavContextHeader
				title={areaTitle}
				backLink={
					<Link
						{...(hasText(workspaceSlug)
							? linkOptions({ to: "/w/$workspaceSlug", params: { workspaceSlug } })
							: linkOptions({ to: "/" }))}
						data-agent-confirm={hasText(workspaceSlug) ? OPENS_WORKSPACE : undefined}
						aria-label={`${areaTitle}: back to app`}
					/>
				}
			/>
		);
		sidebarContent = area;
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
					{Array.from({ length: 4 }).map((_, index) => (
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
				entries={memberEntries({
					workspaceSlug,
					practicesEnabled,
					showConversation,
					choseNoAi,
					isAdmin,
				})}
				adminEntries={isAdmin ? workspaceAdminEntries({ workspaceSlug, isOwner }) : undefined}
				mark={conversationUnread ? { id: "ask-hephaestus", label: "new answer" } : undefined}
			/>
		);
	}

	return (
		<Sidebar
			collapsible="icon"
			finalFocus={() => (choseGetStarted.current ? getStartedHeading() : undefined)}
			{...props}
		>
			<SidebarHeader onClick={handleSectionClick}>
				<SidebarBrand {...brand} />
				{area === undefined && administrationWorkspaceSlug === undefined && (
					<WorkspaceSwitcher
						Account={workspaceAccount}
						loading={workspacesLoading}
						workspaces={workspaces}
						activeWorkspace={activeWorkspace}
						onWorkspaceChange={(workspace) => {
							setOpenMobile(false);
							onWorkspaceChange?.(workspace);
						}}
						onAddWorkspace={
							onAddWorkspace && (workspaces.length > 0 || workspaceCreation === "allowed")
								? () => {
										setOpenMobile(false);
										onAddWorkspace();
									}
								: undefined
						}
					/>
				)}
				{contextHeader}
			</SidebarHeader>
			<SidebarContent onClick={handleSectionClick}>{sidebarContent}</SidebarContent>
			<SidebarFooter onClick={handleSectionClick}>
				<div className="flex flex-col gap-1">
					{getStarted}
					{account}
				</div>
			</SidebarFooter>
			<SidebarRail />
		</Sidebar>
	);
}

const NO_ENTRIES: readonly NavigationEntry[] = [];

function WorkspaceEntries({
	entries,
	adminEntries = NO_ENTRIES,
	mark,
}: {
	entries: readonly NavigationEntry[];
	adminEntries?: readonly NavigationEntry[];
	mark?: EntryMark;
}) {
	const siblings = [...entries, ...adminEntries];
	return (
		<>
			<NavEntries label="Workspace" entries={entries} siblings={siblings} mark={mark} />
			{adminEntries.length > 0 && (
				<NavEntries label="Admin" showLabel entries={adminEntries} siblings={siblings} />
			)}
		</>
	);
}
