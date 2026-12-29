import { Link } from "@tanstack/react-router";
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

import { workspaceAdminEntries } from "@/lib/commands/admin-pages";
import { memberEntries, nonMemberEntries } from "@/lib/commands/member-pages";
import type { NavigationEntry } from "@/lib/commands/navigation-entry";
import { GET_STARTED_ID, getStartedHeading } from "@/lib/get-started-id";
import { hasText } from "@/lib/text";

import { NavContextHeader } from "./NavContextHeader";
import { NavEntries, NavList } from "./NavEntries";
import { SidebarBrand, type SidebarBrandProps } from "./SidebarBrand";
import { WorkspaceSwitcher } from "./WorkspaceSwitcher";

export interface AppSidebarProps extends React.ComponentProps<typeof Sidebar> {
	/** The mark, the name, and the controls beside them: the same on every page. */
	brand: SidebarBrandProps;
	/** What a new member does next, above the foot. */
	getStarted?: ReactNode;
	/** The person's row at the foot, with their menu. */
	account: ReactNode;
	/**
	 * The entries of a second sidebar, such as instance administration, in place of the workspace's. The
	 * switcher makes room for the way back.
	 */
	area?: ReactNode;
	isAdmin: boolean;
	isOwner?: boolean;
	/** Shows Ask Hephaestus above the switcher, with the conversation of the active workspace; the container decides from membership and setup. */
	showConversation: boolean;
	conversationUnread?: boolean;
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
	showConversation,
	conversationUnread = false,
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
	brand,
	getStarted,
	account,
	area,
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
	// What is for the person and not a page of the workspace, above the switcher.
	let personalEntries: ReactNode = null;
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
				title="Back to app"
				backLink={
					hasText(workspaceSlug) ? (
						<Link to="/w/$workspaceSlug" params={{ workspaceSlug }} />
					) : (
						<Link to="/" />
					)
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
		if (administrationWorkspaceSlug === undefined) {
			personalEntries = (
				<SidebarMenu>
					<SidebarMenuItem>
						<SidebarMenuSkeleton showIcon />
					</SidebarMenuItem>
				</SidebarMenu>
			);
		}
		sidebarContent = (
			<SidebarGroup>
				<SidebarMenu>
					{Array.from({ length: 3 }).map((_, index) => (
						<SidebarMenuItem key={index}>
							<SidebarMenuSkeleton showIcon />
						</SidebarMenuItem>
					))}
				</SidebarMenu>
			</SidebarGroup>
		);
	} else if (activeWorkspace) {
		const { workspaceSlug, practicesEnabled } = activeWorkspace;
		const entries = memberEntries({ workspaceSlug, practicesEnabled, showConversation, isAdmin });
		const adminEntries = isAdmin ? workspaceAdminEntries({ workspaceSlug, isOwner }) : undefined;
		const personal = entries.filter(({ id }) => id === CONVERSATION);
		if (personal.length > 0) {
			personalEntries = (
				<NavList
					label="Personal"
					entries={personal}
					siblings={entries}
					mark={conversationUnread ? { id: CONVERSATION, label: "new answer" } : undefined}
				/>
			);
		}
		sidebarContent = (
			<WorkspaceEntries
				entries={entries.filter(({ id }) => id !== CONVERSATION)}
				adminEntries={adminEntries}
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
				{personalEntries}
				{area === undefined && administrationWorkspaceSlug === undefined && (
					<WorkspaceSwitcher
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

const CONVERSATION = "ask-hephaestus";
const NO_ENTRIES: readonly NavigationEntry[] = [];

function WorkspaceEntries({
	entries,
	adminEntries = NO_ENTRIES,
}: {
	entries: readonly NavigationEntry[];
	adminEntries?: readonly NavigationEntry[];
}) {
	const siblings = [...entries, ...adminEntries];
	return (
		<>
			<NavEntries label="Workspace" entries={entries} siblings={siblings} />
			{adminEntries.length > 0 && (
				<NavEntries label="Admin" showLabel entries={adminEntries} siblings={siblings} />
			)}
		</>
	);
}
