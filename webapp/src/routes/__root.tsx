import type { QueryClient } from "@tanstack/react-query";
import {
	CatchBoundary,
	createRootRouteWithContext,
	HeadContent,
	type LinkOptions,
	linkOptions,
	Outlet,
	useLocation,
	useMatches,
	useNavigate,
	useRouter,
} from "@tanstack/react-router";
import {
	lazy,
	type ReactNode,
	type Ref,
	type RefObject,
	Suspense,
	useEffect,
	useImperativeHandle,
	useRef,
	useState,
} from "react";
import { AccountRef } from "@/domain/items/AccountRef";

import { useActiveWorkspaceSlug } from "@/app/access/use-active-workspace";
import { useWorkspaceAccess } from "@/app/access/use-workspace-access";
import { organizationPage } from "@/app/shell/commands/admin-pages";
import {
	COMMAND_PALETTE_SHORTCUT,
	isInModalDialog,
	useShellShortcut,
} from "@/app/shell/keyboard-shortcuts";
import { AccountMenu } from "@/app/shell/layout/AccountMenu";
import { AppShell } from "@/app/shell/layout/AppShell";
import { PhoneNavigationButton } from "@/app/shell/layout/PhoneNavigationButton";
import { PublicFooter } from "@/app/shell/layout/PublicFooter";
import { PublicHeader } from "@/app/shell/layout/PublicHeader";
import { RouteAnnouncer } from "@/app/shell/RouteAnnouncer";
import { useSidebarOpen } from "@/app/shell/sidebar-open";
import { AppSidebar } from "@/app/shell/sidebar/AppSidebar";
import { EnvironmentBadge } from "@/app/shell/sidebar/EnvironmentBadge";
import { InstanceNavigation } from "@/app/shell/sidebar/InstanceNavigation";
import type { ShellSearch } from "@/app/shell/sidebar/SidebarBrand";
import {
	useConversationAnswers,
	useChoseNoAi,
	useConversationInNavigation,
} from "@/app/shell/use-conversation-in-navigation";
import { useWorkspaceSwitcher } from "@/app/shell/use-workspace-switcher";
import { useLoginNavigation } from "@/areas/accounts/hooks/use-login-navigation";
import { usePasskeySignIn } from "@/areas/accounts/hooks/use-passkey-sign-in";
import { useSignInProviders } from "@/areas/accounts/hooks/use-sign-in-providers";
import { passkeysSupported } from "@/areas/accounts/lib/passkey-support";
import { LoginDialog } from "@/areas/accounts/signin/LoginDialog";
import { prefillConversationDraft } from "@/areas/mentoring/conversations/composer-drafts";
import { useConversationUnread } from "@/areas/mentoring/conversations/use-conversation-unread";
import { usePublicUsagePublished } from "@/areas/operations/installation/public-usage/use-public-usage-published";
import { useWorkspaceCreation } from "@/areas/organizations/workspaces/hooks/use-workspace-creation";
import { SkipToContent } from "@/components/patterns/navigation/SkipToContent";
import { StandardPageSurface } from "@/components/patterns/page/StandardPageSurface";
import { PageError } from "@/components/patterns/status/PageError";
import { ToastHost } from "@/components/ui/ToastHost";
import { type SettingsView, settingsIn, settingsViewOf } from "@/domain/navigation/settings-pages";
import { hasMinimumWorkspaceRole } from "@/domain/workspaces/workspace-roles";
import environment from "@/environment";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import { useIsMobile } from "@/lib/hooks/use-mobile";
import { isSignInProvider } from "@/lib/sign-in-providers";
import { toast } from "@/lib/toast";
import { OPENS_WORKSPACE } from "@/modules/platform/navigation/shared/open-confirmation";
import { pageTitle } from "@/modules/platform/navigation/shared/page-title";
import { pageOf } from "@/modules/platform/navigation/shared/page-view";
import { type AuthContextType, useAuth } from "@/runtime/auth/AuthContext";
import { safeReturnTo } from "@/runtime/auth/return-to";
import { FeatureFlagDevTools } from "@/runtime/feature-flags/FeatureFlagDevTools";
import { isConversationPanelExcludedRoute, isConversationRoute } from "./-conversation-panel-route";
import { showConversationUnavailable } from "./-conversation-unavailable";
import { PageSectionContainer } from "./-PageSectionContainer";

const PrivacyOnly = lazy(async () => import("./-PrivacyOnly"));
const GlobalConversationPanel = lazy(async () => import("./-GlobalConversationPanel"));
/** The settings load when someone opens them. */
const SettingsContainer = lazy(async () => import("./-settings/SettingsContainer"));
/** The restore notice loads after the page, only for someone who signed in. */
const RestoreNoticeContainer = lazy(async () => import("./-RestoreNoticeContainer"));
/**
 * The command palette loads when someone points at or focuses its button, or presses the shortcut;
 * only the button loads with every page, and UI SDK Command stays out of the entry chunk. One import
 * serves the early load and the open, so the first open does not wait.
 */
const importCommandPalette = async () => import("@/app/shell/CommandPaletteContainer");
let commandPaletteImport: ReturnType<typeof importCommandPalette> | undefined;
const loadCommandPalette = async () => (commandPaletteImport ??= importCommandPalette());
const CommandPaletteContainer = lazy(loadCommandPalette);
/**
 * `?`, G then a letter, and the sheet that lists the shortcuts load in their own chunk after the page.
 * The shortcuts with a command key listen in the entry, so they work before it arrives.
 */
const KeyboardShortcutsContainer = lazy(
	async () => import("@/app/shell/KeyboardShortcutsContainer"),
);

interface MyRouterContext {
	queryClient: QueryClient;
	auth: AuthContextType | undefined;
}

declare module "@tanstack/react-router" {
	interface StaticDataRouteOption {
		surface?: "standard" | "bleed" | "fullscreen" | "auth";
	}
}

function setupOwed(context: unknown): boolean {
	return typeof context === "object" && context !== null && "setupOwed" in context
		? context.setupOwed === true
		: false;
}

function RootLayout() {
	const { organizationSuspended } = useAuth();
	const { pathname } = useLocation();
	// A step between a sign-in page and the app replaces the main content, which can hold focus.
	const keepFocusInMain = useFocusOnLeave("main-content");
	const surface = useMatches({
		select: (matches) => {
			for (let index = matches.length - 1; index >= 0; index -= 1) {
				// A page that a member must finish first, such as setup, stands alone while it is owed.
				if (setupOwed(matches[index]?.context)) {
					return "setup";
				}
				const matchSurface = matches[index]?.staticData.surface;
				if (matchSurface) {
					return matchSurface;
				}
			}
			return "standard";
		},
	});

	return (
		<>
			<HeadContent />
			<SkipToContent />
			{organizationSuspended === true && (
				<main ref={keepFocusInMain} id="main-content" tabIndex={-1}>
					<Suspense fallback={null}>
						<PrivacyOnly />
					</Suspense>
				</main>
			)}
			{organizationSuspended !== true &&
				(surface === "auth" || surface === "setup" ? (
					<main ref={keepFocusInMain} id="main-content" tabIndex={-1}>
						{surface === "setup" ? (
							<StandardPageSurface>
								<Outlet />
							</StandardPageSurface>
						) : (
							<Outlet />
						)}
					</main>
				) : (
					<AppLayout surface={surface} pathname={pathname} mainRef={keepFocusInMain} />
				))}
			<ToastHost />
		</>
	);
}

/** The app around a page: the sidebar, or for a reader who is not signed in a header and a footer. */
function AppLayout({
	surface,
	pathname,
	mainRef,
}: {
	surface: "standard" | "bleed" | "fullscreen";
	pathname: string;
	mainRef: Ref<HTMLElement>;
}) {
	const publicUsagePublished = usePublicUsagePublished();
	const { isAuthenticated } = useAuth();
	const conversationUnread = useConversationUnread(usePageConversation());
	const narrow = useIsMobile();
	const [sidebarOpen, setSidebarOpen] = useSidebarOpen();
	const actions = useRef<PaletteActions>(null);
	// On a phone the sidebar closes, so its focus returns to the button that opens it.
	const searchButton = useRef<HTMLButtonElement>(null);
	const menuButton = useRef<HTMLButtonElement>(null);
	const search: ShellSearch = {
		ref: searchButton,
		onOpen: () => actions.current?.openSearch(),
		onPrepare: () => {
			// The open reports a failed load, through its boundary.
			loadCommandPalette().catch(() => undefined);
		},
	};
	let header: ReactNode;
	if (!isAuthenticated) {
		header = <PublicHeaderContainer />;
	} else if (narrow) {
		header = (
			<PhoneNavigationButton
				ref={menuButton}
				waiting={conversationUnread ? "New answer" : undefined}
			/>
		);
	}

	return (
		<>
			<AppShell
				sidebarOpen={sidebarOpen}
				onSidebarOpenChange={setSidebarOpen}
				fullscreen={surface === "fullscreen"}
				mainRef={mainRef}
				header={header}
				sidebar={
					isAuthenticated ? (
						<AppSidebarContainer
							pathname={pathname}
							search={search}
							accountRef={narrow ? undefined : menuButton}
							actions={actions}
							conversationUnread={conversationUnread}
						/>
					) : undefined
				}
				footer={
					!isAuthenticated && surface !== "fullscreen" ? (
						<PublicFooter showPublicUsage={publicUsagePublished} />
					) : undefined
				}
			>
				{isAuthenticated && <ShellOverlays ref={actions} searchButton={searchButton} />}
				{/* The settings page is the same dialog on its own. */}
				{isAuthenticated && !isSettingsRoute(pathname) && (
					<SettingsOverlay menuButton={menuButton} />
				)}
				{isAuthenticated && <RestoreNotice showBanner={!isAdminConsoleRoute(pathname)} />}
				{surface === "standard" ? (
					<StandardPageSurface className="flex-1">
						<PageSectionContainer>
							<Outlet />
						</PageSectionContainer>
					</StandardPageSurface>
				) : (
					<div
						className={surface === "fullscreen" ? "flex min-h-0 min-w-0 flex-1 flex-col" : "flex-1"}
					>
						<Outlet />
					</div>
				)}
			</AppShell>
			<FeatureFlagDevTools />
		</>
	);
}

/**
 * The panel's code did not load, often a file replaced by a deploy. `React.lazy` keeps that failure,
 * so the toast offers a page load. A panel that fails after it loaded
 * has its own boundary, in `-GlobalConversationPanel.tsx`.
 */
function ConversationPanelUnavailable() {
	useEffect(() => showConversationUnavailable({ again: false }), []);
	return null;
}

/** The person's settings over the page they are on, while the address asks for them. */
function SettingsOverlay({ menuButton }: { menuButton: RefObject<HTMLButtonElement | null> }) {
	const { settings: view } = Route.useSearch();
	const navigate = useNavigate();
	// A link on the page takes focus back. The entry of a menu is gone by then, so its button does.
	const router = useRouter();
	const opener = useRef<HTMLElement>(null);
	useEffect(
		() =>
			router.subscribe("onBeforeNavigate", ({ fromLocation, toLocation }) => {
				if (
					settingsIn(fromLocation?.search) === undefined &&
					settingsIn(toLocation.search) !== undefined
				) {
					const focused = document.activeElement;
					opener.current = focused instanceof HTMLElement ? focused : null;
				}
			}),
		[router],
	);
	// Mounted from the first open on, so that its closing can run.
	const [loaded, setLoaded] = useState(false);
	if (view !== undefined && !loaded) {
		setLoaded(true);
	}
	return (
		loaded && (
			<CatchBoundary
				getResetKey={() => view ?? "closed"}
				onCatch={() => {
					// The closed settings render the same failure once more.
					if (view === undefined) {
						return;
					}
					showUnavailable("the settings");
					void navigate({
						to: ".",
						search: (previous) => ({ ...previous, settings: undefined }),
						hash: true,
						replace: true,
						resetScroll: false,
					});
				}}
				errorComponent={ChunkUnavailable}
			>
				<Suspense fallback={null}>
					<SettingsContainer
						view={view}
						finalFocus={() => {
							const link = opener.current;
							return link !== null && link.isConnected && link !== document.body
								? link
								: menuButton.current;
						}}
					/>
				</Suspense>
			</CatchBoundary>
		)
	);
}

/** The settings page, whose address has a section but no `settings` parameter of its own. */
function isSettingsRoute(pathname: string): boolean {
	return /^\/settings(?:\/|$)/u.test(pathname);
}

/** The instance console and a workspace's console: the notice of a restore is for everyone else. */
function isAdminConsoleRoute(pathname: string): boolean {
	return /^\/admin(?:\/|$)/u.test(pathname) || /^\/w\/[^/]+\/admin(?:\/|$)/u.test(pathname);
}

function RestoreNoticeUnavailable() {
	return null;
}

/** Optional note: a chunk that does not load leaves its place empty and says nothing. */
function RestoreNotice({ showBanner }: { showBanner: boolean }) {
	return (
		<CatchBoundary getResetKey={() => "restore-notice"} errorComponent={RestoreNoticeUnavailable}>
			<Suspense fallback={null}>
				<RestoreNoticeContainer showBanner={showBanner} />
			</Suspense>
		</CatchBoundary>
	);
}

/** The announcer sits above the layout, whose auth and app branches each remount what they hold. */
function RootRoute() {
	return (
		<>
			<RouteAnnouncer />
			<RootLayout />
		</>
	);
}

export const Route = createRootRouteWithContext<MyRouterContext>()({
	validateSearch: (
		search,
	): {
		login?: boolean;
		chromeWorkspace?: string;
		settings?: SettingsView;
	} => ({
		settings: settingsViewOf(search.settings),
		chromeWorkspace:
			typeof search.chromeWorkspace === "string" && search.chromeWorkspace.trim().length > 0
				? search.chromeWorkspace
				: undefined,
		login: search.login === true || search.login === "true" ? true : undefined,
	}),
	// Fallback tab title; the deepest match that sets its own `head` wins.
	head: () => ({ meta: [{ title: pageTitle() }] }),
	component: RootRoute,
	// An address no route matches is `routes/$.tsx`, which sets a title; this serves a thrown `notFound()`.
	notFoundComponent: NotFound,
});

/**
 * The code of the palette or of the shortcuts did not load, often a file replaced by a deploy.
 * `React.lazy` keeps that failure, so each later request offers a page load again, not a retry.
 */
function ChunkUnavailable() {
	return null;
}

function showUnavailable(what: string) {
	toast.error(`We could not open ${what}.`, {
		action: { label: "Reload page", onAction: () => window.location.reload() },
	});
}

interface PaletteActions {
	openSearch: () => void;
	showKeyboardShortcuts: () => void;
}

/**
 * The Cmd+K / Ctrl+K listener loads with every page. The palette loads when someone points at or
 * focuses its button, or on the first open. The shortcuts without a modifier and their sheet load
 * after the page.
 */
function CommandPaletteControls({
	ref,
	canAskAboutPage,
	onAskHephaestus,
}: {
	/** The sidebar runs the same actions as the keyboard shortcuts. */
	ref: Ref<PaletteActions>;
	canAskAboutPage: boolean;
	/** Puts a question in the conversation's draft and opens it; absent where the palette offers no question. */
	onAskHephaestus?: (draft: string) => void;
}) {
	const [open, setOpen] = useState(false);
	// Mounted from the first open on, so a second open does not wait for the code again.
	const [loaded, setLoaded] = useState(false);
	// Until the code arrives, the palette shows nothing, so a second press must not cancel the open.
	const [ready, setReady] = useState(false);
	const [failed, setFailed] = useState(false);
	const [sheetOpen, setSheetOpen] = useState(false);
	const [sheetFailed, setSheetFailed] = useState(false);
	const openPalette = () => {
		if (failed) {
			showUnavailable("the search");
			return;
		}
		setLoaded(true);
		setOpen(true);
		loadCommandPalette()
			.then(() => setReady(true))
			// The boundary below reports it.
			.catch(() => undefined);
	};
	// The palette opens only outside a modal dialog. The key is taken either way, so the browser's own
	// Ctrl+K does not move focus out of the dialog to its search bar.
	useShellShortcut(COMMAND_PALETTE_SHORTCUT, (event) => {
		if (open && ready) {
			setOpen(false);
		} else if (!isInModalDialog(event)) {
			openPalette();
		}
	});
	const showKeyboardShortcuts = () => {
		if (sheetFailed) {
			showUnavailable("the keyboard shortcuts");
			return;
		}
		setSheetOpen(true);
	};
	useImperativeHandle(ref, () => ({ openSearch: openPalette, showKeyboardShortcuts }));
	return (
		<>
			{loaded && (
				<CatchBoundary
					getResetKey={() => 0}
					onCatch={() => {
						setOpen(false);
						setFailed(true);
						showUnavailable("the search");
					}}
					errorComponent={ChunkUnavailable}
				>
					<Suspense fallback={null}>
						<CommandPaletteContainer
							canAskAboutPage={canAskAboutPage}
							open={open}
							onOpenChange={setOpen}
							onShowKeyboardShortcuts={showKeyboardShortcuts}
							onAskHephaestus={onAskHephaestus}
						/>
					</Suspense>
				</CatchBoundary>
			)}
			<CatchBoundary
				getResetKey={() => 0}
				// Nobody asked for it yet: the next request reports it.
				onCatch={() => setSheetFailed(true)}
				errorComponent={ChunkUnavailable}
			>
				<Suspense fallback={null}>
					<KeyboardShortcutsContainer sheetOpen={sheetOpen} onSheetOpenChange={setSheetOpen} />
				</Suspense>
			</CatchBoundary>
		</>
	);
}

function NotFound() {
	return <PageError cause="not-found" />;
}

/** The page context, live updates and unread indicator share one workspace and access check. */
function usePageConversation() {
	const { pathname } = useLocation();
	const { isAuthenticated, isLoading } = useAuth();
	const { workspaceSlug, chromeWorkspaceSlug } = useActiveWorkspaceSlug();
	const answers = useConversationAnswers();
	return isAuthenticated &&
		!isLoading &&
		answers &&
		workspaceSlug === chromeWorkspaceSlug &&
		!isConversationPanelExcludedRoute(pathname)
		? workspaceSlug
		: undefined;
}

/** Search and Ask Hephaestus: everything that the shell opens over the page. */
function ShellOverlays({
	ref,
	searchButton,
}: {
	ref: Ref<PaletteActions>;
	searchButton: RefObject<HTMLButtonElement | null>;
}) {
	const { getUserId } = useAuth();
	const { chromeWorkspaceSlug } = useActiveWorkspaceSlug();
	const pageWorkspaceSlug = usePageConversation();
	const navigate = useNavigate();
	const location = useLocation();
	const { pathname } = location;
	const page = pageOf(location);
	const palette = useRef<PaletteActions>(null);
	const canAskAboutPage = pageWorkspaceSlug !== undefined;
	const [request, setRequest] = useState<{ page: string; workspace: string; draft: boolean }>();
	if (
		request &&
		(request.page !== page || request.workspace !== chromeWorkspaceSlug || !canAskAboutPage)
	) {
		setRequest(undefined);
	}
	useImperativeHandle(ref, () => ({
		openSearch: () => palette.current?.openSearch(),
		showKeyboardShortcuts: () => palette.current?.showKeyboardShortcuts(),
	}));
	// Opens the conversation with a question in its draft; the developer reads it and sends it. The panel
	// opens over this page where it shows, and the conversation page opens elsewhere.
	const askHephaestus = (draft: string) => {
		if (chromeWorkspaceSlug === undefined) {
			return;
		}
		if (draft) {
			prefillConversationDraft(chromeWorkspaceSlug, draft);
		}
		if (canAskAboutPage) {
			setRequest({ page, workspace: chromeWorkspaceSlug, draft: draft !== "" });
		} else {
			void navigate({
				to: "/w/$workspaceSlug/conversation",
				params: { workspaceSlug: chromeWorkspaceSlug },
			});
		}
	};

	return (
		<>
			<CommandPaletteControls
				key={getUserId() ?? ""}
				ref={palette}
				canAskAboutPage={canAskAboutPage}
				// The full conversation page already offers a composer.
				onAskHephaestus={isConversationRoute(pathname) ? undefined : askHephaestus}
			/>
			{canAskAboutPage && (
				<CatchBoundary
					key={pageWorkspaceSlug}
					getResetKey={() => request}
					errorComponent={ConversationPanelUnavailable}
				>
					<Suspense fallback={null}>
						<GlobalConversationPanel
							returnFocus={searchButton}
							workspaceSlug={pageWorkspaceSlug}
							request={request}
							onClose={() => setRequest(undefined)}
						/>
					</Suspense>
				</CatchBoundary>
			)}
		</>
	);
}

function homeOf(workspaceSlug: string | undefined): LinkOptions {
	return workspaceSlug === undefined
		? linkOptions({ to: "/" })
		: linkOptions({ to: "/w/$workspaceSlug", params: { workspaceSlug } });
}

function AppSidebarContainer({
	pathname,
	search,
	accountRef,
	actions,
	conversationUnread,
}: {
	pathname: string;
	search: ShellSearch;
	accountRef: Ref<HTMLButtonElement> | undefined;
	actions: RefObject<PaletteActions | null>;
	conversationUnread: boolean;
}) {
	const { userProfile, logout, getUserProfilePictureUrl, isAppAdmin, hasRole } = useAuth();
	const navigate = useNavigate();
	const switchWorkspace = useWorkspaceSwitcher();
	const workspaceAccess = useWorkspaceAccess();
	const {
		chromeWorkspace,
		chromeWorkspaceSlug,
		workspaces,
		administrationWorkspace,
		administrationWorkspaceSlug,
		selfLogin,
		userName: workspaceUserName,
		role,
	} = workspaceAccess;
	const showConversation = useConversationInNavigation();
	const choseNoAi = useChoseNoAi();
	// Read only where the sidebar says "No workspace".
	const workspaceCreation = useWorkspaceCreation({
		enabled: !workspaceAccess.isLoading && workspaces.length === 0,
	});

	const isOrganizationAdmin = hasRole("organization_admin");
	const organization = organizationPage(pathname, { isOrganizationAdmin });
	let areaNavigation: ReactNode;
	if (/^\/admin(?:\/|$)/u.test(pathname)) {
		areaNavigation = (
			<InstanceNavigation
				organization={organization}
				isOrganizationAdmin={isOrganizationAdmin}
				workspaceSlug={chromeWorkspaceSlug}
			/>
		);
	}

	return (
		<AppSidebar
			workspaceAccount={AccountRef}
			brand={{
				home: homeOf(chromeWorkspaceSlug),
				homeConfirm: chromeWorkspaceSlug === undefined ? undefined : OPENS_WORKSPACE,
				environment: environment.deployment.nameBesideProduction !== undefined && (
					<EnvironmentBadge
						name={environment.deployment.nameBesideProduction}
						build={environment.build}
						isAppAdmin={isAppAdmin}
					/>
				),
				search,
			}}
			area={areaNavigation}
			areaTitle={organization ? "Organization administration" : undefined}
			account={
				<AccountMenu
					isOrganizationAdmin={isOrganizationAdmin}
					ref={accountRef}
					name={
						workspaceUserName ??
						(userProfile && `${userProfile.firstName} ${userProfile.lastName}`.trim())
					}
					username={selfLogin}
					email={userProfile?.email}
					avatarUrl={getUserProfilePictureUrl()}
					workspaceSlug={chromeWorkspaceSlug}
					isAppAdmin={isAppAdmin}
					help={{
						isAdmin: isAppAdmin || workspaceAccess.isAdmin,
						build: environment.build,
						onShowKeyboardShortcuts: () => actions.current?.showKeyboardShortcuts(),
					}}
					onSignOut={() => {
						void logout();
					}}
				/>
			}
			isAdmin={workspaceAccess.isAdmin}
			isOwner={hasMinimumWorkspaceRole(role, "OWNER")}
			showConversation={showConversation}
			choseNoAi={choseNoAi}
			conversationUnread={conversationUnread}
			workspaces={workspaces}
			activeWorkspace={chromeWorkspace}
			administrationWorkspace={administrationWorkspace}
			administrationWorkspaceSlug={administrationWorkspaceSlug}
			administrationWorkspaceError={
				administrationWorkspaceSlug !== undefined && workspaceAccess.error !== undefined
					? {
							error: workspaceAccess.error,
							onRetry: workspaceAccess.refetch,
							pending: workspaceAccess.retryPending,
						}
					: undefined
			}
			onWorkspaceChange={(workspace) => {
				void switchWorkspace(workspace);
			}}
			onAddWorkspace={() => {
				void navigate({ to: "/workspaces/new" });
			}}
			workspacesLoading={workspaceAccess.isLoading}
			workspaceCreation={workspaceCreation}
		/>
	);
}

function PublicHeaderContainer() {
	const openLogin = useLoginNavigation();
	const { login: open } = Route.useSearch();
	const { session, sessionRetryPending, retrySession, login, devLogin } = useAuth();
	const location = useLocation();
	const router = useRouter();
	const showLogin = Boolean(open);
	const landing = session === "signed-out" && location.pathname === "/" && passkeysSupported();
	const providers = useSignInProviders(showLogin || landing);
	const returnTo = safeReturnTo(
		location.maskedLocation?.search.returnTo ??
			router.buildLocation({
				to: ".",
				search: (previous) => ({ ...previous, login: undefined }),
				hash: true,
			}).href,
	);
	const offersDirect =
		landing && providers.status === "ready" && providers.providers.some(isSignInProvider);
	const passkey = usePasskeySignIn(returnTo, {
		open: showLogin,
		shown: showLogin || offersDirect,
		showChoices: showLogin ? undefined : openLogin,
	});
	const direct =
		offersDirect && passkey.status !== "unsupported"
			? { pending: passkey.status === "pending", onSignIn: passkey.onSignIn }
			: undefined;
	return (
		<>
			<PublicHeader
				session={session === "signed-in" ? "loading" : session}
				sessionRetryPending={sessionRetryPending}
				onSignIn={openLogin}
				onRetrySession={retrySession}
				passkey={direct}
			/>
			<LoginDialog
				passkey={passkey}
				open={showLogin}
				host={window.location.host}
				options={providers}
				onSignIn={(registrationId) => login(registrationId, returnTo)}
				onDevSignIn={async (username) => devLogin(username, returnTo)}
				onClose={() => {
					if (location.maskedLocation) {
						router.history.back();
					} else {
						void router.navigate({
							to: ".",
							search: (previous) => ({ ...previous, login: undefined }),
							hash: true,
							replace: true,
							resetScroll: false,
						});
					}
				}}
			/>
		</>
	);
}
