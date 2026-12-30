import { Link } from "@tanstack/react-router";
import { createContext, use, type ComponentProps } from "react";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { WorkLink, WorkWorkspace } from "@/components/patterns/details/WorkLink";
import type { PracticeReviewLevel } from "./review-levels";

/** Only the list route owns the record stack. A standalone review must navigate back to that route. */
export const ReviewPageWorkspace = createContext<string | undefined>(undefined);

export function ReviewRecordLink({
	entry,
	single,
	...props
}: Omit<ComponentProps<"a">, "href"> & { entry: PracticeReviewLevel; single?: boolean }) {
	const workspaceSlug = use(ReviewPageWorkspace);
	const member = use(WorkWorkspace);
	if (entry.kind === "item" && member !== undefined) {
		return <WorkLink {...props} itemId={entry.id} hash="reviews" />;
	}
	if (workspaceSlug === undefined) {
		return <DetailStackLink {...props} entry={entry} single={single} />;
	}
	return (
		<Link
			{...props}
			to="/w/$workspaceSlug/admin/practices/reviews"
			params={{ workspaceSlug }}
			search={detailSearch(entry)}
		/>
	);
}
