import { lazy, Suspense } from "react";

import { LevelBodySkeleton } from "@/areas/reviews/admin/practice-reviews/LevelBodySkeleton";
import type { RecordRef } from "@/areas/reviews/admin/practice-reviews/review-layers";
import {
	PRACTICE_REVIEW_LEVEL_LABELS,
	type PracticeReviewLevel,
} from "@/areas/reviews/admin/practice-reviews/review-levels";
import { DetailDrawerStack } from "@/components/patterns/details/drawer/DetailDrawerStack";
import { levelPathAt } from "@/components/patterns/details/drawer/level-path";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { DrawerBody } from "@/components/ui/drawer";

const ReviewDrawerRecord = lazy(async () => import("./-ReviewDrawerRecord"));
const labelOf = (entry: PracticeReviewLevel) => PRACTICE_REVIEW_LEVEL_LABELS[entry.kind];

interface PracticeReviewDrawerProps {
	workspaceSlug: string;
	stack: PracticeReviewLevel[];
	onClose: (depth: number) => void;
	onOpenOverTrace: (record: RecordRef) => void;
}

export function PracticeReviewDrawer({
	workspaceSlug,
	stack,
	onClose,
	onOpenOverTrace,
}: PracticeReviewDrawerProps) {
	const pathAt = levelPathAt(stack, { pageLabel: "Practice reviews", labelOf });
	return (
		<DetailDrawerStack stack={stack} onClose={onClose}>
			{(entry, level) => {
				const path = pathAt(level);
				return (
					<Suspense
						fallback={
							<>
								<LevelHeader current={labelOf(entry)} loading nested={level.nested} path={path} />
								<DrawerBody aria-busy="true">
									<LevelBodySkeleton />
								</DrawerBody>
							</>
						}
					>
						<ReviewDrawerRecord
							entry={entry}
							workspaceSlug={workspaceSlug}
							nested={level.nested}
							path={path}
							onOpenOverTrace={onOpenOverTrace}
						/>
					</Suspense>
				);
			}}
		</DetailDrawerStack>
	);
}
