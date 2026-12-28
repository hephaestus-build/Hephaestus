import { type QueryClient, useQuery } from "@tanstack/react-query";
import { rememberStartPage } from "@/areas/mentor/home/start-page";

import {
	CatchBoundary,
	createRootRouteWithContext,
	HeadContent,
	Outlet,
	useLocation,
	useMatch,
	useMatches,
	useNavigate,
	useRouter,
} from "@tanstack/react-router";
import { createInputController } from "@ui-sdk/core/input";
import { cn } from "cn";
import {
	createContext,
	lazy,
	type ReactNode,
	type Ref,
	Suspense,
	use,
	useEffect,
	useImperativeHandle,
	useRef,
	useState,
} from "react";

import {
	getMemberOnboardingOptions,
	getMyHomeActivityOptions,
} from "@/api/@tanstack/react-query.gen";
import { getWorkspaceOverviewAttentionOptions } from "@/api/@tanstack/react-query/getWorkspaceOverviewAttention.gen";
import { LoginDialog } from "@/areas/accounts/auth/LoginDialog";
import { useLoginNavigation } from "@/areas/accounts/hooks/use-login-navigation";
import { useSignInProviders } from "@/areas/accounts/hooks/use-sign-in-providers";
import { useConversationUnread } from "@/areas/mentor/hooks/use-conversation-unread";
import { prefillConversationDraft } from "@/areas/mentor/lib/composer-drafts";
import { usePublicUsagePublished } from "@/areas/operations/hooks/use-public-usage-published";
import { useWaitingProductFeedback } from "@/areas/operations/hooks/use-waiting-product-feedback";
import { ProductFeedbackButton } from "@/areas/operations/product-feedback/ProductFeedbackButton";
import type { ProductFeedbackComposerView } from "@/areas/operations/product-feedback/ProductFeedbackDialog";
import { useWorkspaceCreation } from "@/areas/workspaces/hooks/use-workspace-creation";
import { CommandPaletteButton } from "@/components/patterns/navigation/command-palette/CommandPaletteButton";
import Footer from "@/components/patterns/navigation/Footer";
import Header from "@/components/patterns/navigation/Header";
import { RouteAnnouncer } from "@/components/patterns/navigation/RouteAnnouncer";
import {
	AppSidebar,
	type SidebarContext,
} from "@/components/patterns/navigation/sidebar/AppSidebar";
import { SkipToContent } from "@/components/patterns/navigation/SkipToContent";
import { PageNotice, StandardPageSurface } from "@/components/patterns/page/StandardPageSurface";
import { PageError } from "@/components/patterns/status/PageError";
import { Kbd } from "@/components/ui/kbd";
import { SidebarInset, SidebarProvider, SidebarTrigger } from "@/components/ui/sidebar";
import { ToastHost } from "@/components/ui/ToastHost";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import environment from "@/environment";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import {
	useConversationAnswers,
	useConversationInNavigation,
} from "@/hooks/use-conversation-in-navigation";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { useIsMobile } from "@/hooks/use-mobile";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { useWorkspaceSwitcher } from "@/hooks/use-workspace-switcher";
import { pageOf } from "@/lib/commands/page-view";
import {
	COMMAND_PALETTE_SHORTCUT,
	FEEDBACK_SHORTCUT,
	isInModalDialog,
	useShellShortcut,
	SIDEBAR_SHORTCUT,
	shortcutAria,
	shortcutLabel,
} from "@/lib/keyboard-shortcuts";
import { toScmProviderType } from "@/lib/provider/provider-terms";
import { toast } from "@/lib/toast";
import { WorkProviderContext } from "@/lib/work-provider-context";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import { workspaceRouteAccess } from "@/lib/workspace-route-access";
import { type AuthContextType, useAuth } from "@/runtime/auth/AuthContext";
import { inlinePasskey } from "@/runtime/auth/passkey-challenge";
import { safeReturnTo } from "@/runtime/auth/return-to";
import { FeatureFlagDevTools } from "@/runtime/feature-flags/FeatureFlagDevTools";
import { BACKGROUND_POLL_MS } from "@/runtime/tanstack-query/query-defaults";
import { useProviderColors } from "@/runtime/theme/provider-colors";
import { isConversationPanelExcludedRoute, isConversationRoute } from "./-conversation-panel-route";
import { showConversationUnavailable } from "./-conversation-unavailable";
import { PageSectionContainer } from "./-PageSectionContainer";

const GlobalConversationPanel = lazy(async () => import("./-GlobalConversationPanel"));
/** Get started loads only for a member whose list can show; a member who hid it never downloads it. */
const GetStartedOfferContainer = lazy(async () => import("./-GetStartedOfferContainer"));
/** The restore notice loads after the page, only for someone who signed in. */
const RestoreNoticeContainer = lazy(async () => import("./-RestoreNoticeContainer"));
/**
 * The feedback composer loads when someone points at or focuses its button, or presses the shortcut;
 * only the button loads with every page. One import serves the early load and the open, so the first
 * open does not wait, and a failed load fails the open the same way.
 */
const importProductFeedbackComposer = async () => import("./-ProductFeedbackComposer");
let productFeedbackComposerImport: ReturnType<typeof importProductFeedbackComposer> | undefined;
const loadProductFeedbackComposer = async () =>
	(productFeedbackComposerImport ??= importProductFeedbackComposer());
const ProductFeedbackComposer = lazy(loadProductFeedbackComposer);
/**
 * The command palette loads the same way: only its header button and its shortcut load with every
 * page, and UI SDK Command stays out of the entry chunk.
 */
const importCommandPalette = async () => import("./-CommandPaletteContainer");
let commandPaletteImport: ReturnType<typeof importCommandPalette> | undefined;
const loadCommandPalette = async () => (commandPaletteImport ??= importCommandPalette());
const CommandPaletteContainer = lazy(loadCommandPalette);
/**
 * `?`, G then a letter, and the sheet that lists the shortcuts load in their own chunk after the page.
 * The shortcuts with a command key listen in the entry, so they work before it arrives.
 */
const KeyboardShortcutsContainer = lazy(async () => import("./-KeyboardShortcutsContainer"));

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
			{surface === "auth" || surface === "setup" ? (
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
			)}
			<ToastHost />
		</>
	);
}

/** The app around a page: sidebar, header, footer, and Get started. Sign-in pages have none of it. */
function AppLayout({
	surface,
	pathname,
	mainRef,
}: {
	surface: "standard" | "bleed" | "fullscreen";
	pathname: string;
	mainRef: Ref<HTMLElement>;
}) {
	const getStarted = useGetStartedOffer(pathname);
	const publicUsagePublished = usePublicUsagePublished();
	const { isAuthenticated } = useAuth();

	return (
		<>
			<ProviderColors />
			<GetStartedPageContext value={getStarted.available}>
				<WorkProviderScope>
					<SidebarProvider shortcut={SIDEBAR_SHORTCUT.keys[0]}>
						<AppSidebarContainer
							getStarted={
								getStarted.mount?.variant === "sidebar" ? (
									<GetStartedOffer mount={getStarted.mount} />
								) : undefined
							}
						/>
						<SidebarInset
							className={cn(
								"mr-[var(--right-sidebar-width,0)] min-w-0",
								// A full-screen page scrolls inside itself: its own scroller follows new messages and
								// brings a linked one into view, which it cannot do while the page grows past the window.
								surface === "fullscreen" && "h-svh",
							)}
						>
							<HeaderContainer />
							<main
								ref={mainRef}
								id="main-content"
								tabIndex={-1}
								className="flex min-h-0 flex-1 flex-col"
							>
								{isAuthenticated && <RestoreNotice showBanner={!isAdminConsoleRoute(pathname)} />}
								{getStarted.mount?.variant === "entry" && (
									// On a narrow window the offer is a line in the page's flow, never over it.
									<PageNotice>
										<GetStartedOffer mount={getStarted.mount} />
									</PageNotice>
								)}
								{surface === "standard" ? (
									<StandardPageSurface className="flex-1">
										<PageSectionContainer>
											<Outlet />
										</PageSectionContainer>
									</StandardPageSurface>
								) : (
									<div
										className={
											surface === "fullscreen" ? "flex min-h-0 min-w-0 flex-1 flex-col" : "flex-1"
										}
									>
										<Outlet />
									</div>
								)}
							</main>
							{surface !== "fullscreen" && (
								<Footer
									buildInfo={environment.buildInfo}
									isProduction={environment.deployment.isProduction}
									showPublicUsage={publicUsagePublished}
								/>
							)}
						</SidebarInset>
					</SidebarProvider>
				</WorkProviderScope>
			</GetStartedPageContext>
			<PublicLoginOverlay />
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

function GetStartedOfferUnavailable() {
	return null;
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

/** Optional guidance: a chunk that does not load leaves its place empty and says nothing. */
function GetStartedOffer({ mount }: { mount: GetStartedMount }) {
	return (
		<CatchBoundary
			getResetKey={() => mount.workspaceSlug}
			errorComponent={GetStartedOfferUnavailable}
		>
			<Suspense fallback={null}>
				<GetStartedOfferContainer key={mount.workspaceSlug} {...mount} />
			</Suspense>
		</CatchBoundary>
	);
}

/** Whether the account menu can link to the reader's Get started page here. */
const GetStartedPageContext = createContext(false);

interface GetStartedMount {
	workspaceSlug: string;
	variant: "sidebar" | "entry";
}

/**
 * Where the reader's Get started offer shows: for the signed-in member's own workspace pages where
 * Ask Hephaestus can show, never for someone who is not a member, and not on the conversation,
 * admin, settings or legal pages. A wide window has the sidebar button; a narrow one a line at the
 * top of the page. An offer the reader hid loads nothing; the Get started page shows it again.
 */
function useGetStartedOffer(pathname: string): {
	available: boolean;
	mount: GetStartedMount | undefined;
} {
	const { isAuthenticated, isLoading } = useAuth();
	const { workspaceSlug } = useActiveWorkspaceSlug();
	const { role, isAdmin } = useWorkspaceAccess();
	const narrow = useIsMobile();
	const available =
		!isLoading &&
		isAuthenticated &&
		workspaceSlug !== undefined &&
		hasMinimumWorkspaceRole(role, "MEMBER") &&
		pathname.startsWith(`/w/${workspaceSlug}`) &&
		!isConversationPanelExcludedRoute(pathname);
	// The workspace layout holds this read already.
	const onboarding = useQuery({
		...getMemberOnboardingOptions({ path: { workspaceSlug: workspaceSlug ?? "" } }),
		enabled: available,
	});
	return {
		available,
		mount:
			// Not on the pages that Get started itself leads to: its own page and the example.
			available &&
			isAdmin &&
			onboarding.data?.getStartedHidden === false &&
			pathname !== `/w/${workspaceSlug}/onboarding` &&
			pathname !== `/w/${workspaceSlug}/example`
				? { workspaceSlug, variant: narrow ? "entry" : "sidebar" }
				: undefined,
	};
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

/**
 * The page a report is sent from, as its route: `/w/$workspaceSlug/practices`, never `/w/acme/practices`.
 * The route names the screen without the workspace, ids or search that the address carries.
 */
function routeOf(fullPath: string | undefined): string {
	if (fullPath === undefined || fullPath === "/") {
		return "/";
	}
	return fullPath.endsWith("/") ? fullPath.slice(0, -1) : fullPath;
}

/**
 * The dialog's code did not load, often a file replaced by a deploy. `React.lazy` keeps that failure,
 * so the toast offers a page load, not a retry.
 */
function FeedbackComposerUnavailable() {
	return null;
}

function showFeedbackUnavailable() {
	toast.error("We could not open the feedback form.", {
		action: { label: "Reload page", onAction: () => window.location.reload() },
	});
}

function ProductFeedbackControls({
	workspaceSlug,
	ref,
}: {
	workspaceSlug?: string;
	/** Search runs the same action as the button and its keyboard shortcut. */
	ref: Ref<() => void>;
}) {
	const route = useMatches({ select: (matches) => routeOf(matches.at(-1)?.fullPath) });
	const [feedbackView, setFeedbackView] = useState<ProductFeedbackComposerView>("closed");
	const [message] = useState(createInputController);
	const feedbackButton = useRef<HTMLButtonElement>(null);
	// Mounted from the first open on, so a closed composer keeps its draft.
	const [composerLoaded, setComposerLoaded] = useState(false);
	const openComposer =
		feedbackView === "open"
			? message.focus
			: () => {
					setFeedbackView("open");
					setComposerLoaded(true);
				};
	useImperativeHandle(ref, () => openComposer);
	useShellShortcut(FEEDBACK_SHORTCUT, (event) => {
		if (!isInModalDialog(event)) {
			openComposer();
		}
	});
	return (
		<>
			<ProductFeedbackButton
				ref={feedbackButton}
				onSendFeedback={openComposer}
				onPrepare={() => {
					// The open reports a failed load, through the boundary below.
					loadProductFeedbackComposer().catch(() => undefined);
				}}
			/>
			{composerLoaded && (
				<CatchBoundary
					getResetKey={() => 0}
					onCatch={() => {
						setFeedbackView("closed");
						showFeedbackUnavailable();
					}}
					errorComponent={FeedbackComposerUnavailable}
				>
					<Suspense fallback={null}>
						<ProductFeedbackComposer
							view={feedbackView}
							onViewChange={setFeedbackView}
							returnFocus={feedbackButton}
							messageController={message}
							route={route}
							workspaceSlug={workspaceSlug}
						/>
					</Suspense>
				</CatchBoundary>
			)}
		</>
	);
}

export const Route = createRootRouteWithContext<MyRouterContext>()({
	validateSearch: (search): { login?: boolean; chromeWorkspace?: string } => ({
		chromeWorkspace:
			typeof search.chromeWorkspace === "string" && search.chromeWorkspace.trim().length > 0
				? search.chromeWorkspace
				: undefined,
		login: search.login === true || search.login === "true" ? true : undefined,
	}),
	// Fallback tab title; the deepest match that sets its own `head` wins.
	head: () => ({ meta: [{ title: "Hephaestus" }] }),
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

/**
 * The search button and the Cmd+K / Ctrl+K listener load with every page. The palette loads when
 * someone points at or focuses the button, or on the first open. The shortcuts without a modifier and
 * their sheet load after the page.
 */
function CommandPaletteControls({
	searchButton,
	canAskAboutPage,
	onSendFeedback,
	onAskHephaestus,
}: {
	searchButton: Ref<HTMLButtonElement>;
	canAskAboutPage: boolean;
	onSendFeedback: () => void;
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
	return (
		<>
			<CommandPaletteButton
				ref={searchButton}
				onOpen={openPalette}
				onPrepare={() => {
					// The open reports a failed load, through the boundary below.
					loadCommandPalette().catch(() => undefined);
				}}
			/>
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
							onSendFeedback={onSendFeedback}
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
					<KeyboardShortcutsContainer
						sheetOpen={sheetOpen}
						onSheetOpenChange={setSheetOpen}
						onSendFeedback={onSendFeedback}
					/>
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
	const workspaceAdminPage = useMatches({
		select: (matches) => hasMinimumWorkspaceRole(workspaceRouteAccess(matches)?.role, "ADMIN"),
	});
	return isAuthenticated &&
		!isLoading &&
		answers &&
		workspaceSlug === chromeWorkspaceSlug &&
		!workspaceAdminPage &&
		!isConversationPanelExcludedRoute(pathname)
		? workspaceSlug
		: undefined;
}

function HeaderContainer() {
	const openLogin = useLoginNavigation();
	const {
		isAuthenticated,
		isLoading,
		session,
		sessionRetryPending,
		retrySession,
		userProfile,
		logout,
		getUserProfilePictureUrl,
		getUserId,
		isAppAdmin,
	} = useAuth();
	const waitingReports = useWaitingProductFeedback(isAppAdmin);
	const { chromeWorkspaceSlug, selfLogin, userName: workspaceUserName } = useWorkspaceAccess();
	const pageWorkspaceSlug = usePageConversation();
	const searchButton = useRef<HTMLButtonElement>(null);
	const navigate = useNavigate();
	const location = useLocation();
	const { pathname } = location;
	const page = pageOf(location);
	const showGetStarted = use(GetStartedPageContext);
	const effectiveName =
		workspaceUserName ?? (userProfile && `${userProfile.firstName} ${userProfile.lastName}`);
	const openFeedback = useRef<() => void>(null);
	const canAskAboutPage = pageWorkspaceSlug !== undefined;
	const [request, setRequest] = useState<{ page: string; workspace: string; draft: boolean }>();
	if (
		request &&
		(request.page !== page || request.workspace !== chromeWorkspaceSlug || !canAskAboutPage)
	) {
		setRequest(undefined);
	}
	const signedIn = !isLoading && isAuthenticated;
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
			<Header
				publicLanding={pathname === "/" && !isAuthenticated}
				sidebarTrigger={isAuthenticated && <SidebarToggle />}
				version={environment.version}
				environmentName={environment.deployment.name}
				isProduction={environment.deployment.isProduction}
				session={session}
				sessionRetryPending={sessionRetryPending}
				name={effectiveName}
				username={selfLogin}
				avatarUrl={getUserProfilePictureUrl()}
				workspaceSlug={chromeWorkspaceSlug}
				commandPalette={
					signedIn ? (
						<CommandPaletteControls
							searchButton={searchButton}
							canAskAboutPage={canAskAboutPage}
							key={getUserId() ?? ""}
							onSendFeedback={() => openFeedback.current?.()}
							// The full conversation page already offers a composer.
							onAskHephaestus={isConversationRoute(pathname) ? undefined : askHephaestus}
						/>
					) : null
				}
				feedbackDialog={
					signedIn ? (
						<ProductFeedbackControls
							key={`${getUserId() ?? ""}:${chromeWorkspaceSlug ?? ""}`}
							workspaceSlug={chromeWorkspaceSlug}
							ref={openFeedback}
						/>
					) : null
				}
				showGetStarted={showGetStarted}
				isAppAdmin={isAppAdmin}
				waitingReports={waitingReports}
				onLogin={openLogin}
				onRetrySession={retrySession}
				onLogout={() => {
					void logout();
				}}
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

/** The tooltip shows the key that the reader's keyboard has. */
function SidebarToggle() {
	return (
		<Tooltip>
			<TooltipTrigger
				render={
					<SidebarTrigger className="-ml-1" aria-keyshortcuts={shortcutAria(SIDEBAR_SHORTCUT)} />
				}
			/>
			<TooltipContent side="bottom">
				<span className="flex items-center gap-2">
					Toggle sidebar <Kbd>{shortcutLabel(SIDEBAR_SHORTCUT)}</Kbd>
				</span>
			</TooltipContent>
		</Tooltip>
	);
}

/**
 * The active workspace's provider colours, on app surfaces only: sign-in reads no workspace. A public
 * activity page wears its own workspace's, whoever reads it, since a visitor has no workspace here.
 */
function ProviderColors() {
	const access = useWorkspaceAccess();
	const own = toScmProviderType(
		access.administrationWorkspace?.providerType ?? access.chromeWorkspace?.providerType,
	);
	const published = useMatch({
		from: "/w/$workspaceSlug/",
		shouldThrow: false,
		select: ({ loaderData }) =>
			loaderData?.status === "ready" ? loaderData.page.providerType : undefined,
	});
	useProviderColors(toScmProviderType(published ?? own));
	return null;
}

/**
 * The noun of the workspace's work, for every surface: only a provider the workspace names, never
 * the fallback. Context reaches portals, so drawers read it too.
 */
function WorkProviderScope({ children }: { children: ReactNode }) {
	const access = useWorkspaceAccess();
	const [workProvider] = scmKindOf(
		access.administrationWorkspace?.providerType ?? access.chromeWorkspace?.providerType,
	);
	return <WorkProviderContext value={workProvider}>{children}</WorkProviderContext>;
}

/** The provider of the workspace's work, when it is one that has its own terms. */
function scmKindOf(providerType: string | undefined): ("GITHUB" | "GITLAB")[] {
	if (providerType === "GITLAB" || providerType === "GITHUB") {
		return [providerType];
	}
	return [];
}

function sidebarContextOf(pathname: string): SidebarContext {
	if (pathname.startsWith("/admin")) {
		return "admin";
	}
	return "main";
}

function AppSidebarContainer({ getStarted }: { getStarted: ReactNode }) {
	const { pathname, searchStr } = useLocation();
	const { isAuthenticated, username, isAppAdmin, getUserId } = useAuth();
	const account = getUserId();
	useEffect(() => {
		if (account !== undefined) {
			rememberStartPage(account, pathname, searchStr);
		}
	}, [account, pathname, searchStr]);
	const waitingReports = useWaitingProductFeedback(isAppAdmin);
	const navigate = useNavigate();
	const switchWorkspace = useWorkspaceSwitcher();
	const workspaceAccess = useWorkspaceAccess();
	const { chromeWorkspace, workspaces, administrationWorkspace, administrationWorkspaceSlug } =
		workspaceAccess;
	const sidebarContext = sidebarContextOf(pathname);
	const overviewAttention = useQuery({
		...getWorkspaceOverviewAttentionOptions({
			// A background badge must not interrupt a member page with an admin challenge.
			...inlinePasskey,
			path: { workspaceSlug: workspaceAccess.adminWorkspaceSlug ?? "" },
		}),
		enabled:
			sidebarContext === "main" &&
			workspaceAccess.isAdmin &&
			(administrationWorkspace ?? chromeWorkspace)?.status === "ACTIVE",
		refetchInterval: BACKGROUND_POLL_MS,
	});
	const homeActivity = useQuery({
		...getMyHomeActivityOptions(),
		enabled:
			isAuthenticated &&
			sidebarContext === "main" &&
			workspaces.some(({ status }) => status === "ACTIVE"),
		staleTime: 30_000,
	});
	const showConversation = useConversationInNavigation();
	const conversationUnread = useConversationUnread(usePageConversation());

	// Read only where the sidebar says "No workspace".
	const workspaceCreation = useWorkspaceCreation({
		enabled: isAuthenticated && !workspaceAccess.isLoading && workspaces.length === 0,
	});

	if (!isAuthenticated || username === undefined) {
		return null;
	}

	const handleWorkspaceChange = (ws: typeof chromeWorkspace) => {
		if (!ws) {
			return;
		}
		void switchWorkspace(ws);
	};

	const handleAddWorkspace = () => {
		void navigate({ to: "/workspaces/new" });
	};

	return (
		<AppSidebar
			getStarted={getStarted}
			overviewNeedsAttention={overviewAttention.isSuccess && overviewAttention.data}
			isAdmin={workspaceAccess.isAdmin}
			isOwner={hasMinimumWorkspaceRole(workspaceAccess.role, "OWNER")}
			waitingReports={waitingReports}
			showConversation={showConversation}
			conversationUnread={conversationUnread}
			homeUnread={homeActivity.isSuccess && homeActivity.data.hasNew}
			showWorkspaceEmptyState={pathname !== "/home"}
			context={sidebarContext}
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
			onWorkspaceChange={handleWorkspaceChange}
			onAddWorkspace={handleAddWorkspace}
			workspacesLoading={workspaceAccess.isLoading}
			workspaceCreation={workspaceCreation}
		/>
	);
}

function PublicLoginOverlay() {
	const { login: open } = Route.useSearch();
	const { isAuthenticated, login, devLogin } = useAuth();
	const location = useLocation();
	const router = useRouter();
	const providers = useSignInProviders(Boolean(open) && !isAuthenticated);
	const returnTo = safeReturnTo(
		location.maskedLocation?.search.returnTo ??
			router.buildLocation({
				to: ".",
				search: (previous) => ({ ...previous, login: undefined }),
				hash: true,
			}).href,
	);
	return (
		<LoginDialog
			open={Boolean(open) && !isAuthenticated}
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
	);
}
