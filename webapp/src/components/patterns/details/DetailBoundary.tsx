import { Navigate, useLocation, useRouter } from "@tanstack/react-router";
import { Suspense, type ReactNode } from "react";

import { useIsMobile } from "@/hooks/use-mobile";

import { DetailLink, type DetailOptions } from "./detail-link";
import type { DetailPanelProps } from "./DetailPanel";
import { stackInSearch } from "./drawer/detail-stack";
import { useLevelParts } from "./drawer/level-parts";
import { LevelPending } from "./drawer/LevelPending";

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
	const router = useRouter();
	const { canOpen, target, depth, detailLink } = useDetailDestination(workspaceSlug, resolve);
	const view = canOpen && target ? resolve(target) : undefined;
	return (
		<DetailLink value={detailLink}>
			{children}
			{target &&
				(view ? (
					<Suspense fallback={<LevelPending onClose={() => router.history.go(-depth)} />}>
						<LoadedPanel
							view={view}
							depth={depth}
							entry={target.state.__TSR_key ?? target.href}
							address={target}
						/>
					</Suspense>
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

/** The drawer loads with the first page that opens in it (`drawer/level-parts.ts`). */
function LoadedPanel(props: DetailPanelProps) {
	const { DetailPanel } = useLevelParts();
	return <DetailPanel {...props} />;
}
