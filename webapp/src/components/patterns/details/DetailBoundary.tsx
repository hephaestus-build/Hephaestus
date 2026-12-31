import { Navigate, useRouter } from "@tanstack/react-router";
import { Suspense, type ReactNode } from "react";

import { useDetailDestination } from "./detail-destination";
import { DetailLink } from "./detail-link";
import type { DetailPanelProps } from "./DetailPanel";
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

/** The drawer loads with the first page that opens in it (`drawer/level-parts.ts`). */
function LoadedPanel(props: DetailPanelProps) {
	const { DetailPanel } = useLevelParts();
	return <DetailPanel {...props} />;
}
