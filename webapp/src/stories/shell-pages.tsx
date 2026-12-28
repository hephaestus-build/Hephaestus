import { Link, linkOptions, useLocation, useMatchRoute, useNavigate } from "@tanstack/react-router";
import { type ReactNode, useRef, useState } from "react";
import { fn } from "storybook/test";

import type { Workspace, WorkspaceListItem } from "@/api/types.gen";
import { AdminFeedbackList } from "@/areas/operations/admin/product-feedback/AdminFeedbackList";
import { openFeedback } from "@/areas/operations/admin/product-feedback/fixtures";
import { LandingPage } from "@/areas/site/landing/LandingPage";
import { ActivityPage } from "@/areas/work/activity/ActivityPage";
import { GetStartedCard } from "@/areas/workspaces/onboarding/GetStartedCard";
import { GetStartedMenuItem } from "@/areas/workspaces/onboarding/GetStartedMenuItem";
import { LineTabsRail, PageTabLink } from "@/components/patterns/details/LineTabsRail";
import { AccountMenu } from "@/components/patterns/navigation/shell/AccountMenu";
import { AppShell } from "@/components/patterns/navigation/shell/AppShell";
import { PhoneNavigationButton } from "@/components/patterns/navigation/shell/PhoneNavigationButton";
import { PublicFooter } from "@/components/patterns/navigation/shell/PublicFooter";
import { PublicHeader } from "@/components/patterns/navigation/shell/PublicHeader";
import type { RunningVersionProps } from "@/components/patterns/navigation/shell/RunningVersion";
import { AppSidebar } from "@/components/patterns/navigation/sidebar/AppSidebar";
import { AreaNavigation } from "@/components/patterns/navigation/sidebar/AreaNavigation";
import { instanceGroups } from "@/components/patterns/navigation/sidebar/instance-area";
import { PageSectionContext } from "@/components/patterns/page/page-section";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { PageSkeleton } from "@/components/patterns/page/PageSkeleton";
import { Section } from "@/components/patterns/page/Section";
import { StandardPageSurface } from "@/components/patterns/page/StandardPageSurface";
import { NoWorkspace, type WorkspaceCreation } from "@/components/patterns/status/NoWorkspace";
import { useIsMobile } from "@/hooks/use-mobile";
import { instanceEntries, workspaceAdminEntries } from "@/lib/commands/admin-pages";
import { memberEntries, nonMemberEntries } from "@/lib/commands/member-pages";
import { currentEntry, type NavigationEntry } from "@/lib/commands/navigation-entry";
import { reportsWaiting } from "@/lib/commands/reports-waiting";
import { entryLabel, PAGE_LABELS } from "@/lib/navigation-labels";

import { ada, OPEN_WORK, OVERVIEW, readyOverview, WORK_LOG } from "./activity-story-data";
import { SettingsExample } from "./settings-example";

export const ORBIT = {
	displayName: "Orbit Labs",
	accountLogin: "orbit-labs",
	workspaceSlug: "orbit",
	workspaceAddress: "https://hephaestus.example/w/orbit",
	id: 1,
	status: "ACTIVE",
	providerType: "GITHUB",
	createdAt: new Date("2025-01-15T00:00:00Z"),
	practicesEnabled: true,
	publishesPublicActivity: false,
	onlyOwner: false,
	linkHosts: [],
} satisfies WorkspaceListItem;

const PRODUCTION: RunningVersionProps = { build: { version: "0.74.0" } };

export interface ShellExampleProps {
	/** `signed-out` shows the landing page, the others a page of the app. */
	reader: "signed-out" | "member" | "admin" | "owner";
	isAppAdmin?: boolean;
	waitingReports?: number;
	conversationUnread?: boolean;
	/** Production where it is absent. */
	running?: RunningVersionProps;
	/** Which steps a new member has done. Absent once they are all done, or the card is put away. */
	getStarted?: { done: number; total: number; next?: string };
	workspaces: WorkspaceListItem[];
	workspacesLoading?: boolean;
	workspaceCreation?: WorkspaceCreation;
	/** The workspace that an instance admin looks after without being a member. */
	administrationWorkspace?: Pick<Workspace, "displayName" | "providerType" | "workspaceSlug">;
	administrationWorkspaceError?: { error: unknown; onRetry: () => void; pending: boolean };
	/** Pages that the example shows at their own address, signed in or not. */
	pages?: Record<string, ReactNode>;
	/** The sidebar starts folded, as for a reader who folded it. */
	startsFolded?: boolean;
}

/**
 * The whole app frame around a real page. The address of the story decides what shows, as in the
 * app, so the links lead from the workspace to instance administration, and Settings opens over it.
 */
export function ShellExample({
	reader,
	isAppAdmin = false,
	waitingReports = 0,
	conversationUnread = false,
	running = PRODUCTION,
	getStarted,
	workspaces,
	workspacesLoading = false,
	workspaceCreation = "allowed",
	administrationWorkspace,
	administrationWorkspaceError,
	startsFolded = false,
	pages,
}: ShellExampleProps) {
	const { pathname } = useLocation();
	const navigate = useNavigate();
	const matchRoute = useMatchRoute();
	const narrow = useIsMobile();
	const [sidebarOpen, setSidebarOpen] = useState(!startsFolded);
	const [startHidden, setStartHidden] = useState(false);
	const menuButton = useRef<HTMLButtonElement>(null);
	const page = pages?.[pathname];

	if (reader === "signed-out") {
		return (
			<AppShell
				sidebarOpen
				onSidebarOpenChange={fn()}
				header={
					<PublicHeader
						session="signed-out"
						sessionRetryPending={false}
						onSignIn={fn()}
						onRetrySession={fn()}
					/>
				}
				footer={<PublicFooter showPublicUsage />}
			>
				{page === undefined ? (
					<LandingPage onSignIn={fn()} />
				) : (
					<StandardPageSurface className="flex-1">{page}</StandardPageSurface>
				)}
			</AppShell>
		);
	}

	const active =
		administrationWorkspace === undefined
			? (workspaces.find((each) => pathname.startsWith(`/w/${each.workspaceSlug}`)) ??
				workspaces[0])
			: undefined;
	const slug = active?.workspaceSlug;
	const isAdmin = reader === "admin" || reader === "owner";
	const search = { onOpen: fn(), ref: undefined };
	const home =
		slug === undefined
			? linkOptions({ to: "/" })
			: linkOptions({ to: "/w/$workspaceSlug/work", params: { workspaceSlug: slug } });
	const current = (entries: readonly NavigationEntry[]) =>
		currentEntry(
			entries,
			({ to, params }, fuzzy) => matchRoute({ to, params, fuzzy, includeSearch: false }) !== false,
		);

	let area: ReactNode;
	let entries: readonly NavigationEntry[] = [];
	if (pathname.startsWith("/admin")) {
		entries = instanceEntries(slug);
		area = (
			<AreaNavigation
				filterLabel="Filter instance administration"
				groups={instanceGroups(slug, waitingReports, current)}
			/>
		);
	} else if (active !== undefined) {
		entries = [
			...memberEntries({
				workspaceSlug: active.workspaceSlug,
				practicesEnabled: active.practicesEnabled,
				showConversation: true,
				isAdmin,
			}),
			...workspaceAdminEntries({ workspaceSlug: active.workspaceSlug, isOwner: true }),
		];
	}
	if (administrationWorkspace !== undefined) {
		entries = nonMemberEntries(administrationWorkspace.workspaceSlug);
	}
	const entry = current(entries);

	return (
		<AppShell
			sidebarOpen={sidebarOpen}
			onSidebarOpenChange={setSidebarOpen}
			header={
				narrow && (
					<PhoneNavigationButton
						ref={menuButton}
						waiting={waitingReports > 0 ? reportsWaiting(waitingReports) : undefined}
					/>
				)
			}
			sidebar={
				<AppSidebar
					brand={{ home, search }}
					area={area}
					getStarted={
						getStarted !== undefined &&
						slug !== undefined &&
						!startHidden && (
							<GetStartedCard
								{...getStarted}
								pageLink={
									<Link
										to="/w/$workspaceSlug/onboarding"
										params={{ workspaceSlug: slug }}
										hash="get-started"
									/>
								}
								onHide={() => setStartHidden(true)}
							/>
						)
					}
					account={
						<AccountMenu
							ref={narrow ? undefined : menuButton}
							name={ada.name}
							username={ada.login}
							email="ada@example.org"
							workspaceSlug={slug}
							isAppAdmin={isAppAdmin}
							waitingReports={waitingReports}
							help={{
								isAdmin: isAdmin || isAppAdmin,
								getStarted: getStarted !== undefined && slug !== undefined && (
									<GetStartedMenuItem
										workspaceSlug={slug}
										done={getStarted.done}
										total={getStarted.total}
									/>
								),
								onShowKeyboardShortcuts: fn(),
							}}
							onSendFeedback={fn()}
							running={running}
							onSignOut={fn()}
						/>
					}
					isAdmin={isAdmin}
					isOwner={reader === "owner"}
					showConversation
					conversationUnread={conversationUnread}
					workspaces={workspaces}
					activeWorkspace={active}
					workspacesLoading={workspacesLoading}
					workspaceCreation={workspaceCreation}
					administrationWorkspace={
						administrationWorkspaceError === undefined ? administrationWorkspace : undefined
					}
					administrationWorkspaceSlug={administrationWorkspace?.workspaceSlug}
					administrationWorkspaceError={administrationWorkspaceError}
					onWorkspaceChange={({ workspaceSlug }) => {
						void navigate({ to: "/w/$workspaceSlug/work", params: { workspaceSlug } });
					}}
					onAddWorkspace={fn()}
				/>
			}
		>
			<StandardPageSurface className="flex-1">
				{page ??
					(workspacesLoading ? (
						<PageSkeleton />
					) : (
						<ExamplePage
							pathname={pathname}
							entry={entry}
							slug={slug}
							workspaceCreation={workspaceCreation}
						/>
					))}
			</StandardPageSurface>
			<SettingsExample finalFocus={() => menuButton.current} />
		</AppShell>
	);
}

/** The page of the address. An address without a page here says so under its own name. */
function ExamplePage({
	pathname,
	entry,
	slug,
	workspaceCreation,
}: {
	pathname: string;
	entry: NavigationEntry | undefined;
	slug: string | undefined;
	workspaceCreation: WorkspaceCreation;
}) {
	if (pathname === "/admin/feedback") {
		return (
			<PageLayout>
				<PageHeader
					title={PAGE_LABELS.reports}
					description="Review reports from users and choose where Hephaestus sends them."
				/>
				<Section title="Reports" description="Resolving a report does not notify the sender.">
					<AdminFeedbackList
						state={{
							status: "ready",
							items: openFeedback,
							filter: "OPEN",
							page: 0,
							totalPages: 1,
							onPageChange: fn(),
						}}
						pendingIds={new Set()}
						onTriage={fn()}
						onFile={fn()}
					/>
				</Section>
			</PageLayout>
		);
	}
	if (pathname === "/" && slug === undefined) {
		return <NoWorkspace creation={workspaceCreation} />;
	}
	if (entry?.id === "activity") {
		return <ExampleWork entry={entry} />;
	}
	return (
		<PageLayout>
			<PageHeader
				title={entry === undefined ? "Another page" : entryLabel(entry.id)}
				description="This page is not a part of the example."
			/>
		</PageLayout>
	);
}

function ExampleWork({ entry }: { entry: NavigationEntry }) {
	const title = entryLabel(entry.id);
	const tabs = (
		<LineTabsRail render={<nav aria-label={title} />} className="justify-start gap-x-4 gap-y-1">
			{entry.pages.map(({ id, tab, link }) => (
				<PageTabLink key={id} page={id} render={<Link {...link} />}>
					{tab}
				</PageTabLink>
			))}
		</LineTabsRail>
	);
	return (
		<PageSectionContext value={{ title, tabs }}>
			<ActivityPage
				providerType="GITHUB"
				account={{ status: "ready", login: ada.login }}
				period={{ kind: "preset", preset: "90d" }}
				onPeriodChange={fn()}
				openWork={{ status: "ready", openWork: OPEN_WORK, login: ada.login }}
				overview={readyOverview(OVERVIEW)}
				timeline={{
					status: "ready",
					stale: false,
					items: WORK_LOG,
					hasMore: false,
					isLoadingMore: false,
					onLoadMore: fn(),
					copy: { open: false, onOpenChange: fn(), state: { status: "loading" }, onCopy: fn() },
				}}
			/>
		</PageSectionContext>
	);
}
