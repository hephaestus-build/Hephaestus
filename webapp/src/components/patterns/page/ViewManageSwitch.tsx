import type { ReactElement } from "react";

import { SegmentedLink, SegmentedLinks } from "@/components/ui/segmented-control";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";

export interface ViewManageSwitchProps {
	/** The page that is open. */
	current: "view" | "manage";
	/** A link without content to the page that everybody reads. */
	view: ReactElement;
	/** A link without content to the page where the same thing is managed. */
	manage: ReactElement;
}

const VIEW_ID = "view-manage-view";
const MANAGE_ID = "view-manage-manage";

/**
 * For a reader who may do both: read a thing as everybody does, or manage it. Each part is a page
 * with its own address, so View is always where a link from elsewhere starts.
 *
 * It stands at the end of the page header's first line. Show it only when the reader can open both
 * pages. This two-part form in the header is for this switch only: tabs choose what a page shows.
 */
export function ViewManageSwitch({ current, view, manage }: ViewManageSwitchProps) {
	// Each page brings its own header. The same part in the new header takes the focus of this one.
	const viewRef = useFocusOnLeave(VIEW_ID);
	const manageRef = useFocusOnLeave(MANAGE_ID);
	return (
		<SegmentedLinks aria-label="View or manage" currentId={current}>
			<SegmentedLink itemId="view" id={VIEW_ID} ref={viewRef} render={view}>
				View
			</SegmentedLink>
			<SegmentedLink itemId="manage" id={MANAGE_ID} ref={manageRef} render={manage}>
				Manage
			</SegmentedLink>
		</SegmentedLinks>
	);
}
