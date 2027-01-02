import { XIcon } from "lucide-react";
import { useState } from "react";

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
import { usePendingSpinner } from "@/lib/use-pending-spinner";

export interface LevelPendingProps {
	/** Called when the reader closes the drawer before the level has loaded. */
	onClose: () => void;
	/** Where focus goes then, when it is not the control that had focus before. */
	finalFocus?: () => HTMLElement | null;
}

/**
 * The first level of a page while the code of the drawers loads.
 *
 * **Use it** only where a page holds a `DetailDrawerStack`. The stack and `DetailBoundary` already render it.
 * **Not for** a level whose data loads: that level shows `LevelHeader` with `loading` and a skeleton of its body.
 *
 * A load of less than a second shows nothing, and the level then opens as each later one does. A longer
 * load opens a drawer with the shape of a level, so the press has an answer and the reader can go back.
 */
export function LevelPending({ onClose, finalFocus }: LevelPendingProps) {
	const shown = usePendingSpinner(true);
	const [closed, setClosed] = useState(false);
	return (
		<Drawer
			open={shown && !closed}
			swipeDirection="right"
			onOpenChange={(open) => {
				if (!open) {
					// The page drops the level at once, not after the exit: code that arrives during the
					// exit would open the level that the reader has just closed.
					setClosed(true);
					onClose();
				}
			}}
		>
			<DrawerContent size="detail" finalFocus={finalFocus}>
				<DrawerHeader className="gap-2">
					<div className="flex items-center gap-2">
						<DrawerClose render={<Button variant="ghost" size="icon-sm" />}>
							<XIcon />
							<span className="sr-only">Close</span>
						</DrawerClose>
					</div>
					<DrawerTitle className="sr-only">Loading details…</DrawerTitle>
					<Skeleton aria-hidden className="h-7 w-full max-w-md" />
				</DrawerHeader>
				<DrawerBody>
					<LoadingRegion label="Loading details…">
						<Skeleton className="h-20 w-full" />
					</LoadingRegion>
				</DrawerBody>
			</DrawerContent>
		</Drawer>
	);
}
