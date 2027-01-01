import { Link, linkOptions, useLocation, useMatchRoute, useNavigate } from "@tanstack/react-router";
import { type ReactNode, useRef, useState } from "react";
import { fn } from "storybook/test";
import { memberships } from "@/domain/integrations/tool-navigation";
import { AccountRef } from "@/domain/items/AccountRef";
import { exampleReference } from "@/stories/integrations/test-data";

import type { Workspace, WorkspaceListItem } from "@/api/types.gen";
import {
	organizationEntries,
	organizationPage,
	instanceEntries,
	workspaceAdminEntries,
} from "@/app/shell/commands/admin-pages";
import { memberEntries, nonMemberEntries } from "@/app/shell/commands/member-pages";
import { reportsWaiting } from "@/app/shell/commands/reports-waiting";
import { AccountMenu } from "@/app/shell/layout/AccountMenu";
import { AppShell } from "@/app/shell/layout/AppShell";
import { PhoneNavigationButton } from "@/app/shell/layout/PhoneNavigationButton";
import { PublicFooter } from "@/app/shell/layout/PublicFooter";
import { PublicHeader } from "@/app/shell/layout/PublicHeader";
import { AppSidebar } from "@/app/shell/sidebar/AppSidebar";
import { EnvironmentBadge } from "@/app/shell/sidebar/EnvironmentBadge";
import { InstanceNavigation } from "@/app/shell/sidebar/InstanceNavigation";
import { LoginDialog } from "@/areas/accounts/signin/LoginDialog";
import { WorkCharts } from "@/areas/context/items/overview/WorkCharts";
import { WorkPage } from "@/areas/context/items/WorkPage";
import { AdminFeedbackList } from "@/areas/operations/productfeedback/admin/AdminFeedbackList";
import { openFeedback } from "@/areas/operations/productfeedback/admin/fixtures";
import { LineTabsRail, PageTabLink } from "@/components/patterns/details/LineTabsRail";
import { PageSectionContext } from "@/components/patterns/page/page-section";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { PageSkeleton } from "@/components/patterns/page/PageSkeleton";
import { Section } from "@/components/patterns/page/Section";
import { StandardPageSurface } from "@/components/patterns/page/StandardPageSurface";
import { NoWorkspace, type WorkspaceCreation } from "@/components/patterns/status/NoWorkspace";
import { currentEntry, type NavigationEntry } from "@/domain/navigation/navigation-entry";
import { entryLabel, PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { useIsMobile } from "@/lib/hooks/use-mobile";
import type { RunningBuild } from "@/lib/running-build";
import { LandingPage } from "@/site/landing/LandingPage";

import { ada } from "./activity-story-data";
import { overviewOf } from "./overview-story-data";
import { SettingsExample } from "./settings-example";
import { attentionExample, tableExample } from "./work-groups";

export const ORBIT = {
	displayName: "Orbit Labs",
	accountLogin: "orbit-labs",
	workspaceSlug: "orbit",
	workspaceAddress: "https://hephaestus.example/w/orbit",
	id: 1,
	status: "ACTIVE",
	sites: [exampleReference({ provider: "GITHUB", kind: "site", id: "1", host: "github.com" })],
	workSources: [],
	activitySources: [
		exampleReference({ provider: "GITHUB", kind: "site", id: "1", host: "github.com" }),
	],
	createdAt: new Date("2025-01-15T00:00:00Z"),
	practicesEnabled: true,
	onlyOwner: false,
	role: "MEMBER",
	linkHosts: [],
} satisfies WorkspaceListItem;

const RELEASE: RunningBuild = { version: "0.74.0" };

export interface ShellExampleProps {
	account?: { name: string; username: string };
	children?: ReactNode;
	/** `signed-out` shows the landing page, the others a page of the app. */
	reader: "signed-out" | "member" | "admin" | "owner";
	isAppAdmin?: boolean;
	isOrganizationAdmin?: boolean;
	waitingReports?: number;
	conversationUnread?: boolean;
	/** Production where it is absent. */
	environmentName?: string;
	build?: RunningBuild;
	workspaces: WorkspaceListItem[];
	workspacesLoading?: boolean;
	workspaceCreation?: WorkspaceCreation;
	/** The workspace that an instance admin looks after without being a member. */
	administrationWorkspace?: Pick<Workspace, "displayName" | "workspaceSlug">;
	administrationWorkspaceError?: { error: unknown; onRetry: () => void; pending: boolean };
	/** The sidebar starts folded, as for a reader who folded it. */
	startsFolded?: boolean;
}

/**
 * The whole app frame around a real page. The address of the story decides what shows, as in the
 * app, so the links lead from the workspace to instance administration, and Settings opens over it.
 */
export function ShellExample({
	account,
	children,
	reader,
	isAppAdmin = false,
	isOrganizationAdmin = false,
	waitingReports = 0,
	conversationUnread = false,
	environmentName,
	build = RELEASE,
	workspaces,
	workspacesLoading = false,
	workspaceCreation = "allowed",
	administrationWorkspace,
	administrationWorkspaceError,
	startsFolded = false,
}: ShellExampleProps) {
	const { pathname } = useLocation();
	const navigate = useNavigate();
	const matchRoute = useMatchRoute();
	const narrow = useIsMobile();
	const [sidebarOpen, setSidebarOpen] = useState(!startsFolded);
	const menuButton = useRef<HTMLButtonElement>(null);

	if (reader === "signed-out") {
		return <SignedOutExample />;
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

	const organization = organizationPage(pathname, { isOrganizationAdmin });
	let area: ReactNode;
	let entries: readonly NavigationEntry[] = [];
	if (pathname.startsWith("/admin")) {
		entries = organization
			? organizationEntries(slug)
			: instanceEntries({ isOrganizationAdmin }, slug);
		area = (
			<InstanceNavigation
				organization={organization}
				isOrganizationAdmin={isOrganizationAdmin}
				workspaceSlug={slug}
				waitingReports={waitingReports}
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
	const entry = currentEntry(
		entries,
		({ to, params }, fuzzy) => matchRoute({ to, params, fuzzy, includeSearch: false }) !== false,
	);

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
					workspaceAccount={AccountRef}
					brand={{
						home,
						environment: environmentName !== undefined && (
							<EnvironmentBadge name={environmentName} build={build} isAppAdmin={isAppAdmin} />
						),
						search,
					}}
					area={area}
					areaTitle={organization ? "Organization administration" : undefined}
					account={
						<AccountMenu
							isOrganizationAdmin={isOrganizationAdmin}
							ref={narrow ? undefined : menuButton}
							name={account?.name ?? ada.reference.title}
							username={account?.username ?? ada.login}
							email={account ? `${account.username}@example.org` : "ada@example.org"}
							workspaceSlug={slug}
							isAppAdmin={isAppAdmin}
							waitingReports={waitingReports}
							help={{
								isAdmin: isAdmin || isAppAdmin,
								build,
								onShowKeyboardShortcuts: fn(),
							}}
							onSendFeedback={fn()}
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
				{workspacesLoading ? (
					<PageSkeleton />
				) : (
					(children ?? (
						<ExamplePage
							pathname={pathname}
							entry={entry}
							slug={slug}
							workspaceCreation={workspaceCreation}
						/>
					))
				)}
			</StandardPageSurface>
			<SettingsExample finalFocus={() => menuButton.current} />
		</AppShell>
	);
}

/** The page of the address. An address without a page here says so under its own name. */
/** The landing page. **Sign in** opens the sign-in window over it. */
function SignedOutExample() {
	const [signInOpen, setSignInOpen] = useState(false);
	const openSignIn = () => setSignInOpen(true);
	return (
		<AppShell
			sidebarOpen
			onSidebarOpenChange={fn()}
			header={
				<PublicHeader
					session="signed-out"
					sessionRetryPending={false}
					onSignIn={openSignIn}
					passkey={{ pending: false, onSignIn: fn() }}
					onRetrySession={fn()}
				/>
			}
			footer={<PublicFooter showPublicUsage />}
		>
			<LandingPage onSignIn={openSignIn} />
			<LoginDialog
				open={signInOpen}
				passkey={{ status: "ready", onSignIn: fn() }}
				host="hephaestus.example.org"
				options={{
					status: "ready",
					providers: [
						{
							registrationId: "github",
							displayName: "GitHub",
							providerType: "GITHUB",
							use: "SIGN_IN",
						},
						{
							registrationId: "gitlab",
							displayName: "GitLab",
							providerType: "GITLAB",
							use: "SIGN_IN",
						},
					],
				}}
				onSignIn={fn()}
				onDevSignIn={fn(async () => undefined)}
				onClose={() => setSignInOpen(false)}
			/>
		</AppShell>
	);
}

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
		return <NoWorkspace creation={workspaceCreation} memberships={memberships} />;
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
			{entry.pages
				.filter(({ tab }) => tab !== undefined)
				.map(({ id, tab, link }) => (
					<PageTabLink key={id} page={id} render={<Link {...link} />}>
						{tab}
					</PageTabLink>
				))}
		</LineTabsRail>
	);
	return (
		<PageSectionContext value={{ title, tabs }}>
			<WorkPage
				title={PAGE_LABELS.activity}
				headingId="your-work-heading"
				tool={{ tools: [], onChange: fn() }}
				period={{ kind: "preset", preset: "90d" }}
				onPeriodChange={fn()}
				insights={
					<>
						{attentionExample}
						<WorkCharts overview={overviewOf({})} />
					</>
				}
				list={tableExample}
			/>
		</PageSectionContext>
	);
}
