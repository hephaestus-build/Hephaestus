import {
	Link,
	type LinkOptions,
	type RegisteredRouter,
	Navigate,
	useElementScrollRestoration,
	useLocation,
	useRouter,
} from "@tanstack/react-router";
import { ArrowLeft, Expand, X } from "lucide-react";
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
import { useIsMobile } from "@/hooks/use-mobile";
import { stackInSearch } from "./drawer/detail-stack";
import { useArrived } from "./drawer/use-arrived";

export interface DetailAddress {
	pathname: string;
	search: Record<string, unknown>;
	hash: string;
}
export interface DetailView {
	title: string;
	content: ReactNode;
}

declare module "@tanstack/react-router" {
	interface HistoryState {
		/** The number of visits since this drawer opened on the underlying page. */
		detailDepth?: number;
	}
}

type DetailOptions = LinkOptions<RegisteredRouter, string, string, string, string>;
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
	resolve,
	children,
}: {
	workspaceSlug: string;
	resolve: (address: DetailAddress) => DetailView | undefined;
	children: ReactNode;
}) {
	const { canOpen, target, depth, detailLink } = useDetailDestination(workspaceSlug, resolve);
	const view = canOpen && target ? resolve(target) : undefined;
	return (
		<DetailLink value={detailLink}>
			{children}
			{target &&
				(view ? (
					<DetailPanel
						view={view}
						depth={depth}
						entry={target.state.__TSR_key ?? target.href}
						address={target}
					/>
				) : (
					<Navigate to={target.pathname} search={target.search} hash={target.hash} replace />
				))}
		</DetailLink>
	);
}

/** Search lives above the workspace boundary. The boundary still resolves the masked address before it opens. */
export function useDetailDestination(
	workspaceSlug: string,
	resolve?: (address: DetailAddress) => DetailView | undefined,
) {
	const router = useRouter();
	const location = useLocation();
	const mobile = useIsMobile();
	const mask = location.maskedLocation;
	const depth = location.state.detailDepth ?? 0;
	const root = `/w/${encodeURIComponent(workspaceSlug)}`;
	const inside = (path: string) => path.startsWith(`${root}/`);
	const target =
		mask &&
		inside(mask.pathname) &&
		Number.isSafeInteger(depth) &&
		depth > 0 &&
		depth <= mask.state.__TSR_index
			? mask
			: undefined;
	const canOpen =
		!mobile &&
		(location.pathname === root || inside(location.pathname)) &&
		(mask === undefined || target !== undefined) &&
		stackInSearch(location.search.detail).length === 0 &&
		!location.search.settings;

	function detailLink(address: DetailOptions): DetailOptions {
		if (!canOpen) {
			return address;
		}
		const destination = router.buildLocation(address);
		const replace = destination.href === target?.href;
		if (
			(!target && destination.pathname === location.pathname) ||
			!inside(destination.pathname) ||
			(resolve !== undefined && !resolve(destination))
		) {
			return address;
		}
		return {
			to: location.pathname,
			// The router compares the underlying search to identify the active link.
			search: (previous) => ({ ...previous, detailPage: destination.href }),
			replace,
			state: { detailDepth: replace ? depth : (target ? depth : 0) + 1 },
			mask: { ...address, unmaskOnReload: true },
			resetScroll: false,
		};
	}
	return { canOpen, target, depth, detailLink };
}
function DetailPanel({
	view,
	depth,
	entry,
	address,
}: {
	view: DetailView;
	depth: number;
	entry: string;
	address: DetailAddress;
}) {
	const router = useRouter();
	const { arrived, mounted } = useArrived();
	return (
		<Drawer
			open={arrived}
			swipeDirection="right"
			onOpenChange={(open, details) => {
				if (!open && mounted.current) {
					details.cancel();
					router.history.go(-depth);
				}
			}}
		>
			<DrawerContent size="detail">
				<DrawerHeader className="flex-row items-center gap-2">
					{depth > 1 && (
						<Button size="sm" variant="ghost" onClick={() => router.history.back()}>
							<ArrowLeft aria-hidden className="rtl:rotate-180" />
							Back
						</Button>
					)}
					<DrawerTitle data-agent-hidden className="min-w-0 flex-1 truncate">
						{view.title}
					</DrawerTitle>
					<Button
						variant="ghost"
						size="sm"
						render={
							<Link to={address.pathname} search={address.search} hash={address.hash} replace />
						}
					>
						<Expand aria-hidden />
						Expand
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
