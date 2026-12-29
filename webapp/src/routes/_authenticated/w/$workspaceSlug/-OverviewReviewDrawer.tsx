import { lazy, Suspense } from "react";

import { recordLevel } from "@/areas/reviews/admin/practice-reviews/review-layers";
import { parsePracticeReviewLevels } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { detailStackKey } from "@/components/patterns/details/drawer/detail-stack";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { useDrawerOpener } from "@/components/patterns/details/drawer/use-drawer-opener";
import { useSearchState } from "@/lib/search-params";

const PracticeReviewDrawer = lazy(async () =>
	import("./admin/practices/reviews/-PracticeReviewDrawer").then((module) => ({
		default: module.PracticeReviewDrawer,
	})),
);

/** The review that the address opens over the Overview or its Activity page. */
export function OverviewReviewDrawer({
	workspaceSlug,
	pageLabel,
	detail,
}: {
	workspaceSlug: string;
	pageLabel: string;
	detail: string[] | undefined;
}) {
	const stack = parsePracticeReviewLevels(detail);
	const controls = useDetailStack();
	const opener = useDrawerOpener(stack.length > 0);
	const setSearch = useSearchState();
	if (stack.length === 0) {
		return null;
	}
	return (
		<Suspense fallback={null}>
			<PracticeReviewDrawer
				workspaceSlug={workspaceSlug}
				pageLabel={pageLabel}
				stack={stack}
				opener={opener}
				onClose={controls.close}
				onOpenOverTrace={(record) => {
					const [trace, over] = stack;
					if (trace?.kind !== "trace") {
						return;
					}
					const level = recordLevel(record);
					if (over === undefined) {
						void controls.push([level]);
					} else {
						void setSearch(
							(search) => ({
								...search,
								detail: [detailStackKey(trace), detailStackKey(level)],
							}),
							{ state: true, replace: true },
						);
					}
				}}
			/>
		</Suspense>
	);
}
