import type { QueryClient } from "@tanstack/react-query";
import {
	CatchBoundary,
	createRootRouteWithContext,
	HeadContent,
	type LinkOptions,
	linkOptions,
	Outlet,
	useLocation,
	useMatch,
	useMatches,
	useNavigate,
	useRouter,
} from "@tanstack/react-router";
import { createInputController } from "@ui-sdk/core/input";
import {
	lazy,
	type ReactNode,
	type Ref,
	type RefObject,
	Suspense,
	useEffect,
	useEffectEvent,
	useImperativeHandle,
	useRef,
	useState,
} from "react";

import { LoginDialog } from "@/areas/accounts/auth/LoginDialog";
import { useLoginNavigation } from "@/areas/accounts/hooks/use-login-navigation";
import { usePasskeySignIn } from "@/areas/accounts/hooks/use-passkey-sign-in";
import { useSignInProviders } from "@/areas/accounts/hooks/use-sign-in-providers";
import { passkeysSupported } from "@/areas/accounts/lib/passkey-support";
import { useConversationUnread } from "@/areas/mentor/hooks/use-conversation-unread";
import { prefillConversationDraft } from "@/areas/mentor/lib/composer-drafts";
import { usePublicUsagePublished } from "@/areas/operations/hooks/use-public-usage-published";
import { useWaitingProductFeedback } from "@/areas/operations/hooks/use-waiting-product-feedback";
import type { ProductFeedbackComposerView } from "@/areas/operations/product-feedback/ProductFeedbackDialog";
import { useWorkspaceCreation } from "@/areas/workspaces/hooks/use-workspace-creation";
import { RouteAnnouncer } from "@/components/patterns/navigation/RouteAnnouncer";
import { AccountMenu } from "@/components/patterns/navigation/shell/AccountMenu";
import { AppShell } from "@/components/patterns/navigation/shell/AppShell";
import { PhoneNavigationButton } from "@/components/patterns/navigation/shell/PhoneNavigationButton";
import { PublicFooter } from "@/components/patterns/navigation/shell/PublicFooter";
import { PublicHeader } from "@/components/patterns/navigation/shell/PublicHeader";
import { AppSidebar } from "@/components/patterns/navigation/sidebar/AppSidebar";
import { EnvironmentBadge } from "@/components/patterns/navigation/sidebar/EnvironmentBadge";
import { InstanceNavigation } from "@/components/patterns/navigation/sidebar/InstanceNavigation";
import type { ShellSearch } from "@/components/patterns/navigation/sidebar/SidebarBrand";
import { SkipToContent } from "@/components/patterns/navigation/SkipToContent";
import { StandardPageSurface } from "@/components/patterns/page/StandardPageSurface";
import { PageError } from "@/components/patterns/status/PageError";
import { ToastHost } from "@/components/ui/ToastHost";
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
import { reportsWaiting } from "@/lib/commands/reports-waiting";
import { type SettingsView, settingsIn, settingsViewOf } from "@/lib/commands/settings-pages";
import {
	COMMAND_PALETTE_SHORTCUT,
	FEEDBACK_SHORTCUT,
	isInModalDialog,
	useShellShortcut,
} from "@/lib/keyboard-shortcuts";
import { pageTitle } from "@/lib/page-title";
import { toScmProviderType } from "@/lib/provider/provider-terms";
import { useSidebarOpen } from "@/lib/sidebar-open";
import { isSignInProvider } from "@/lib/sign-in-providers";
import { toast } from "@/lib/toast";
import { WorkProviderContext } from "@/lib/work-provider-context";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import { type AuthContextType, useAuth } from "@/runtime/auth/AuthContext";
import { safeReturnTo } from "@/runtime/auth/return-to";
import { FeatureFlagDevTools } from "@/runtime/feature-flags/FeatureFlagDevTools";
import { useProviderColors } from "@/runtime/theme/provider-colors";
import { isConversationPanelExcludedRoute, isConversationRoute } from "./-conversation-panel-route";
import { showConversationUnavailable } from "./-conversation-unavailable";
import type { GetStartedContainerProps } from "./-GetStartedContainer";
import { PageSectionContainer } from "./-PageSectionContainer";

const GlobalConversationPanel = lazy(async () => import("./-GlobalConversationPanel"));
/** The first steps load after the page, for a member. */
const GetStartedContainer = lazy(async () => import("./-GetStartedContainer"));
/** The settings load when someone opens them. */
const SettingsContainer = lazy(async () => import("./-settings/SettingsContainer"));
/** The restore notice loads after the page, only for someone who signed in. */
const RestoreNoticeContainer = lazy(async () => import("./-RestoreNoticeContainer"));
/** The feedback composer loads when someone opens it from Help, from Search or with its shortcut. */
const ProductFeedbackComposer = lazy(async () => import("./-ProductFeedbackComposer"));
/**
 * The command palette loads when someone points at or focuses its button, or presses the shortcut;
 * only the button loads with every page, and UI SDK Command stays out of the entry chunk. One import
 * serves the early load and the open, so the first open does not wait.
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
	const { isAuthenticated, isAppAdmin } = useAuth();
	const waitingReports = useWaitingProductFeedback(isAppAdmin);
	const conversationUnread = useConversationUnread(usePageConversation());
	const narrow = useIsMobile();
	const [sidebarOpen, setSidebarOpen] = useSidebarOpen();
	const actions = useRef<ShellActions>(null);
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
				waiting={
					[conversationUnread && "New answer", waitingReports > 0 && reportsWaiting(waitingReports)]
						.filter(Boolean)
						.join(", ") || undefined
				}
			/>
		);
	}

	return (
		<>
			<ProviderColors />
			<WorkProviderScope>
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
								waitingReports={waitingReports}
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
					{isAuthenticated && (
						<ShellOverlays ref={actions} searchButton={searchButton} menuButton={menuButton} />
					)}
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
							className={
								surface === "fullscreen" ? "flex min-h-0 min-w-0 flex-1 flex-col" : "flex-1"
							}
						>
							<Outlet />
						</div>
					)}
				</AppShell>
			</WorkProviderScope>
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
	ready,
	workspaceSlug,
	returnFocus,
	ref,
}: {
	/** The workspace is known. Until then a link to the form waits, because the form starts again with the workspace. */
	ready: boolean;
	workspaceSlug?: string;
	returnFocus: RefObject<HTMLElement | null>;
	/** Help and Search run the same action as the keyboard shortcut. */
	ref: Ref<() => void>;
}) {
	const route = useMatches({ select: (matches) => routeOf(matches.at(-1)?.fullPath) });
	const [feedbackView, setFeedbackView] = useState<ProductFeedbackComposerView>("closed");
	const [message] = useState(createInputController);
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
	// An address with `sendFeedback=true` opens the form. The parameter goes away, so a reload does not open it again.
	const { sendFeedback: asked } = Route.useSearch();
	const navigate = useNavigate();
	const answer = useEffectEvent(() => {
		openComposer();
		void navigate({
			to: ".",
			search: (previous) => ({ ...previous, sendFeedback: undefined }),
			hash: true,
			replace: true,
			resetScroll: false,
		});
	});
	useEffect(() => {
		if (asked === true && ready) {
			answer();
		}
	}, [asked, ready]);
	useShellShortcut(FEEDBACK_SHORTCUT, (event) => {
		if (!isInModalDialog(event)) {
			openComposer();
		}
	});
	return (
		composerLoaded && (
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
						returnFocus={returnFocus}
						messageController={message}
						route={route}
						workspaceSlug={workspaceSlug}
					/>
				</Suspense>
			</CatchBoundary>
		)
	);
}

export const Route = createRootRouteWithContext<MyRouterContext>()({
	validateSearch: (
		search,
	): {
		login?: boolean;
		chromeWorkspace?: string;
		settings?: SettingsView;
		sendFeedback?: boolean;
	} => ({
		sendFeedback: search.sendFeedback === true || undefined,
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
	onSendFeedback,
	onAskHephaestus,
}: {
	/** The sidebar runs the same actions as the keyboard shortcuts. */
	ref: Ref<PaletteActions>;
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
	return isAuthenticated &&
		!isLoading &&
		answers &&
		workspaceSlug === chromeWorkspaceSlug &&
		!isConversationPanelExcludedRoute(pathname)
		? workspaceSlug
		: undefined;
}

/** What the controls of the shell open over the page. */
interface ShellActions extends PaletteActions {
	sendFeedback: () => void;
}

/** Search, feedback and Ask Hephaestus: everything that the shell opens over the page. */
function ShellOverlays({
	ref,
	searchButton,
	menuButton,
}: {
	ref: Ref<ShellActions>;
	searchButton: RefObject<HTMLButtonElement | null>;
	/** The person's row, or the menu button of a phone, whose menu held the control that opened one. */
	menuButton: RefObject<HTMLButtonElement | null>;
}) {
	const { getUserId } = useAuth();
	const { chromeWorkspaceSlug, isLoading: workspaceLoading } = useActiveWorkspaceSlug();
	const pageWorkspaceSlug = usePageConversation();
	const navigate = useNavigate();
	const location = useLocation();
	const { pathname } = location;
	const page = pageOf(location);
	const palette = useRef<PaletteActions>(null);
	const openFeedback = useRef<() => void>(null);
	const canAskAboutPage = pageWorkspaceSlug !== undefined;
	const [request, setRequest] = useState<{ page: string; workspace: string; draft: boolean }>();
	if (
		request &&
		(request.page !== page || request.workspace !== chromeWorkspaceSlug || !canAskAboutPage)
	) {
		setRequest(undefined);
	}
	const sendFeedback = () => openFeedback.current?.();
	useImperativeHandle(ref, () => ({
		openSearch: () => palette.current?.openSearch(),
		showKeyboardShortcuts: () => palette.current?.showKeyboardShortcuts(),
		sendFeedback,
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
				onSendFeedback={sendFeedback}
				// The full conversation page already offers a composer.
				onAskHephaestus={isConversationRoute(pathname) ? undefined : askHephaestus}
			/>
			<ProductFeedbackControls
				key={`${getUserId() ?? ""}:${chromeWorkspaceSlug ?? ""}`}
				ready={!workspaceLoading}
				workspaceSlug={chromeWorkspaceSlug}
				returnFocus={menuButton}
				ref={openFeedback}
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

function AppSidebarContainer({
	pathname,
	search,
	accountRef,
	actions,
	waitingReports,
	conversationUnread,
}: {
	pathname: string;
	search: ShellSearch;
	accountRef: Ref<HTMLButtonElement> | undefined;
	actions: RefObject<ShellActions | null>;
	waitingReports: number;
	conversationUnread: boolean;
}) {
	const { userProfile, logout, getUserProfilePictureUrl, isAppAdmin } = useAuth();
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
	// Read only where the sidebar says "No workspace".
	const workspaceCreation = useWorkspaceCreation({
		enabled: !workspaceAccess.isLoading && workspaces.length === 0,
	});
	const isMember = chromeWorkspaceSlug !== undefined && role !== undefined;

	let areaNavigation: ReactNode;
	if (/^\/admin(?:\/|$)/u.test(pathname)) {
		areaNavigation = (
			<InstanceNavigation workspaceSlug={chromeWorkspaceSlug} waitingReports={waitingReports} />
		);
	}

	return (
		<AppSidebar
			brand={{
				home: homeOf(chromeWorkspaceSlug),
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
			account={
				<AccountMenu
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
					waitingReports={waitingReports}
					help={{
						isAdmin: isAppAdmin || workspaceAccess.isAdmin,
						getStarted: isMember && (
							<GetStarted workspaceSlug={chromeWorkspaceSlug} variant="menu" />
						),
						build: environment.build,
						onShowKeyboardShortcuts: () => actions.current?.showKeyboardShortcuts(),
					}}
					onSendFeedback={() => actions.current?.sendFeedback()}
					onSignOut={() => {
						void logout();
					}}
				/>
			}
			getStarted={
				isMember &&
				!isAdminConsoleRoute(pathname) &&
				// The pages that it leads to.
				pathname !== `/w/${chromeWorkspaceSlug}/onboarding` &&
				pathname !== `/w/${chromeWorkspaceSlug}/example` && (
					<GetStarted workspaceSlug={chromeWorkspaceSlug} variant="card" />
				)
			}
			isAdmin={workspaceAccess.isAdmin}
			isOwner={hasMinimumWorkspaceRole(role, "OWNER")}
			showConversation={showConversation}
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

/** Optional: without its code, the sidebar and Help leave Get started out. Search still finds its page. */
function GetStarted(props: GetStartedContainerProps) {
	return (
		<CatchBoundary getResetKey={() => props.workspaceSlug} errorComponent={ChunkUnavailable}>
			<Suspense fallback={null}>
				<GetStartedContainer {...props} />
			</Suspense>
		</CatchBoundary>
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
