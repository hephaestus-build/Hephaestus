import {
	type HistoryState,
	Link,
	type LinkOptions,
	type RegisteredRouter,
	Navigate,
	useElementScrollRestoration,
	useLocation,
	useRouter,
} from "@tanstack/react-router";
import { ArrowLeft, ChevronDown, ChevronUp, Expand, X } from "lucide-react";
import {
	Suspense,
	createContext,
	type ReactNode,
	useContext,
	useLayoutEffect,
	useRef,
} from "react";

import { Button } from "@/components/ui/button";
import {
	Drawer,
	DrawerBody,
	DrawerClose,
	DrawerContent,
	DrawerHeader,
	DrawerTitle,
} from "@/components/ui/drawer";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { useMediaQuery } from "@/hooks/use-media-query";
import { useIsMobile } from "@/hooks/use-mobile";
import { useFocusedShortcut } from "@/lib/keyboard-shortcuts";
import { stackInSearch } from "./drawer/detail-stack";
import { useArrived } from "./drawer/use-arrived";

export interface DetailAddress {
	pathname: string;
	search: Record<string, unknown>;
	hash: string;
}
export interface DetailView {
	title: string;
	/** Keep the dialog name when the content already shows its own heading. */
	titleInContent?: boolean;
	content: ReactNode;
	/** Neighbours in the filtered list, in display order. */
	navigation?: { noun: string; previous?: DetailOptions; next?: DetailOptions };
}

declare module "@tanstack/react-router" {
	interface HistoryState {
		/** The number of visits since this drawer opened on the underlying page. */
		detailDepth?: number;
		detailParent?: DetailAddress;
		/** A list and its workspace can both resolve the same item. Only the opener handles it. */
		detailMode?: "detail" | "list";
	}
}

type DetailOptions = LinkOptions<RegisteredRouter, string, string, string, string>;
const SelectedDetailPath = createContext<string | undefined>(undefined);
/** Keep the originating row selected when a nested link replaces its detail. */
export function useSelectedDetailPath() {
	return useContext(SelectedDetailPath);
}

const DismissDetail = createContext<(() => void) | undefined>(undefined);
export function useDismissDetail() {
	return useContext(DismissDetail);
}

const DetailLink = createContext<(address: DetailOptions) => DetailOptions>((address) => address);

/** Pass a typed linkOptions destination. Outside a workspace it stays a normal page link. */
export function useDetailLink() {
	return useContext(DetailLink);
}

/** The workspace resolves only destinations whose parameters and access it has checked.
 * A masked route does not run the destination's beforeLoad or loader.
 */
export function DetailBoundary({
	workspaceSlug,
	mode = "detail",
	resolve,
	children,
}: {
	workspaceSlug: string;
	/** A list keeps its rows usable beside the panel. On a phone the panel fills the screen. */
	mode?: HistoryState["detailMode"];
	resolve: (address: DetailAddress) => DetailView | undefined;
	children: ReactNode;
}) {
	const router = useRouter();
	const location = useLocation();
	const mobile = useIsMobile();
	const list = mode === "list";
	// Reserve 29rem for the panel only if the list still fits beside it.
	const narrow = useMediaQuery("(width < 72rem)");
	const beside = list && !narrow;
	const mask = location.maskedLocation;
	const depth = location.state.detailDepth ?? 0;
	const root = `/w/${encodeURIComponent(workspaceSlug)}`;
	const inside = (path: string) => path.startsWith(`${root}/`);
	const target =
		mask &&
		(location.state.detailMode ?? "detail") === mode &&
		inside(mask.pathname) &&
		Number.isSafeInteger(depth) &&
		depth > 0 &&
		depth <= mask.state.__TSR_index
			? mask
			: undefined;
	const canOpen =
		(list || !mobile) &&
		(location.pathname === root || inside(location.pathname)) &&
		(mask === undefined || target !== undefined) &&
		stackInSearch(location.search.detail).length === 0 &&
		!location.search.settings;
	const view = canOpen && target ? resolve(target) : undefined;
	const parent = list && target && depth > 1 ? location.state.detailParent : undefined;
	const trail =
		parent && typeof parent.pathname === "string" && inside(parent.pathname)
			? resolve(parent)?.title
			: undefined;
	function detailLink(address: DetailOptions): DetailOptions {
		if (!canOpen) {
			return address;
		}
		const destination = router.buildLocation(address);
		if (
			(!target && destination.pathname === location.pathname) ||
			!inside(destination.pathname) ||
			!resolve(destination)
		) {
			return address;
		}
		const replace =
			target !== undefined &&
			(destination.href === target.href || (list && address.replace === true));
		const origin =
			list && target && !replace && view?.navigation
				? { pathname: target.pathname, search: target.search, hash: target.hash }
				: parent;
		return {
			replace,
			to: location.pathname,
			// The router compares the underlying search to identify the active link.
			search: (previous) => ({ ...previous, detailPage: destination.href }),
			state: {
				detailMode: mode,
				detailDepth: replace ? depth : (target ? depth : 0) + 1,
				detailParent: origin,
			},
			mask: { ...address, unmaskOnReload: true },
			resetScroll: false,
		};
	}
	return (
		<DetailLink value={detailLink}>
			<DismissDetail value={list && view ? () => router.history.go(-depth) : undefined}>
				{list ? (
					<SelectedDetailPath
						value={view && (trail === undefined ? target?.pathname : parent?.pathname)}
					>
						<div className={view && beside ? "pe-116" : undefined}>{children}</div>
					</SelectedDetailPath>
				) : (
					children
				)}
				{target &&
					(view ? (
						<DetailPanel
							list={list}
							beside={beside}
							trail={trail}
							view={view}
							depth={depth}
							entry={target.state.__TSR_key ?? target.href}
							address={target}
						/>
					) : (
						<Navigate to={target.pathname} search={target.search} hash={target.hash} replace />
					))}
			</DismissDetail>
		</DetailLink>
	);
}

function DetailPanel({
	list,
	beside,
	trail,
	view,
	depth,
	entry,
	address,
}: {
	list: boolean;
	beside: boolean;
	trail?: string;
	view: DetailView;
	depth: number;
	entry: string;
	address: DetailAddress;
}) {
	const router = useRouter();
	const { arrived, mounted } = useArrived();
	const panel = useRef<HTMLDivElement>(null);
	const detailLink = useDetailLink();
	const navigation = list ? view.navigation : undefined;
	function move(neighbour?: DetailOptions) {
		if (neighbour) {
			void router.navigate(detailLink({ ...neighbour, replace: true }));
		}
	}
	useFocusedShortcut(
		panel,
		navigation?.previous ? "ArrowUp" : null,
		() => move(navigation?.previous),
		{ allowInInput: false },
	);
	useFocusedShortcut(panel, navigation?.next ? "ArrowDown" : null, () => move(navigation?.next), {
		allowInInput: false,
	});
	return (
		<Drawer
			open={arrived}
			modal={!beside}
			swipeDirection="right"
			onOpenChange={(open, details) => {
				if (!open && mounted.current) {
					details.cancel();
					if (beside && details.reason === "outside-press") {
						return;
					}
					router.history.go(-depth);
				}
			}}
		>
			<DrawerContent
				ref={panel}
				size={list ? "panel" : "detail"}
				className={
					list
						? "max-md:my-0 data-[side=right]:max-md:mr-0 data-[side=right]:max-md:h-dvh data-[side=right]:max-md:w-full"
						: undefined
				}
			>
				<DrawerHeader className="flex-row items-center gap-2">
					{depth > 1 && (
						<Button
							size={list ? "icon-sm" : "sm"}
							variant="ghost"
							aria-label="Back"
							onClick={() => router.history.back()}
						>
							<ArrowLeft aria-hidden className="rtl:rotate-180" />
							{!list && "Back"}
						</Button>
					)}
					<DrawerTitle data-agent-hidden className="min-w-0 flex-1 truncate" aria-live="polite">
						{trail !== undefined && <>{trail} › </>}
						{view.titleInContent === true ? (
							<span className="sr-only">{view.title}</span>
						) : (
							view.title
						)}
					</DrawerTitle>
					{navigation && (
						<>
							<Button
								variant="ghost"
								size="icon-sm"
								aria-label={`Previous ${navigation.noun}`}
								disabled={!navigation.previous}
								onClick={() => move(navigation.previous)}
							>
								<ChevronUp aria-hidden />
							</Button>
							<Button
								variant="ghost"
								size="icon-sm"
								aria-label={`Next ${navigation.noun}`}
								disabled={!navigation.next}
								onClick={() => move(navigation.next)}
							>
								<ChevronDown aria-hidden />
							</Button>
						</>
					)}
					<Button
						variant="ghost"
						size={list ? "icon-sm" : "sm"}
						aria-label="Expand"
						render={
							<Link to={address.pathname} search={address.search} hash={address.hash} replace />
						}
					>
						<Expand aria-hidden />
						{!list && "Expand"}
					</Button>
					<DrawerClose render={<Button size="icon-sm" variant="ghost" aria-label="Close" />}>
						<X aria-hidden />
					</DrawerClose>
				</DrawerHeader>
				<DetailBody key={entry} id={`detail-${entry}`}>
					<Suspense
						fallback={
							<LoadingRegion label="Loading details…">
								<Skeleton className="h-16 w-full" />
							</LoadingRegion>
						}
					>
						{view.content}
					</Suspense>
				</DetailBody>
			</DrawerContent>
		</Drawer>
	);
}

function DetailBody({ id, children }: { id: string; children: ReactNode }) {
	const content = useRef<HTMLDivElement>(null);
	const saved = useElementScrollRestoration({ id });
	// The router restores on navigation, when the new body's loading state can still be shorter
	// than the saved offset. Give the read a chance to fill the drawer before restoring it.
	useLayoutEffect(() => {
		const element = content.current;
		const body = element?.parentElement;
		if (!body || !saved || saved.scrollY === 0) {
			return;
		}
		let position = body.scrollTop;
		const observer = new ResizeObserver(() => {
			body.scrollTop = saved.scrollY;
			position = body.scrollTop;
			if (position >= saved.scrollY - 1) {
				observer.disconnect();
			}
		});
		function stopOnScroll() {
			if (body?.scrollTop !== position) {
				observer.disconnect();
			}
		}
		observer.observe(element);
		body.addEventListener("scroll", stopOnScroll);
		return () => {
			observer.disconnect();
			body.removeEventListener("scroll", stopOnScroll);
		};
	}, [saved]);
	return (
		<DrawerBody data-scroll-restoration-id={id}>
			<div ref={content} className="flow-root">
				{children}
			</div>
		</DrawerBody>
	);
}
