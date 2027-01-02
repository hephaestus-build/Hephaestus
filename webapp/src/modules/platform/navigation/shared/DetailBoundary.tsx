import { Navigate, useRouter } from "@tanstack/react-router";
import { Suspense, type ReactNode } from "react";

import {
	useDetailDestination,
	type DetailAddress,
	type DetailView,
} from "@/components/patterns/details/detail-destination";
import { DetailLink } from "@/components/patterns/details/detail-link";
import type { DetailPanelProps } from "@/components/patterns/details/DetailPanel";
import { useLevelParts } from "@/components/patterns/details/drawer/level-parts";
import { LevelPending } from "@/components/patterns/details/drawer/LevelPending";

/**
 * Opens a page of the workspace in a drawer over the page that linked to it.
 *
 * **Use it** once, around the pages of a workspace. Links inside it that use `useDetailLink` then open over the current page.
 * **Not for** the levels of one page, such as a practice and its feedback: use `DetailDrawerStack`.
 *
 * The workspace resolves only the destinations whose parameters and access it has checked. Another
 * destination opens as its own page. A masked route does not run the `beforeLoad` or the loader of the destination.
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

/** The drawer loads with the first page that opens in it (`drawer/level-parts.ts`). */
function LoadedPanel(props: DetailPanelProps) {
	const { DetailPanel } = useLevelParts();
	return <DetailPanel {...props} />;
}
