import { Link, linkOptions, useMatch } from "@tanstack/react-router";
import type { ComponentProps } from "react";
import { useDetailLink } from "@/components/patterns/details/detail-link";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";

interface ReviewLinkProps extends Omit<ComponentProps<"a">, "href"> {
	workspaceSlug: string;
	reviewId: string;
	view?: "workspace";
}

/**
 * A link to one review, by its ID.
 *
 * **Use it** wherever a row, a badge or a sentence leads to a review, so each of them opens the same place.
 * **Not for** a link to reviewed work: use `WorkLink`. Not for a link to another level of the drawer: use `DetailStackLink`.
 *
 * Inside a workspace, the review opens as a level of the detail drawer. Outside one, it is a normal page
 * link. With `view="workspace"`, an instance admin who is not a member stays inside administration.
 */
export function ReviewLink({ workspaceSlug, reviewId, view, ...props }: ReviewLinkProps) {
	const detailLink = useDetailLink();
	const administered = useMatch({
		from: "/_authenticated/w/$workspaceSlug",
		shouldThrow: false,
		select: (match) => match.context.administrationWorkspace?.workspaceSlug,
	});
	// The verified target of a nonmember instance admin grants access only inside /admin.
	if (view === "workspace" && administered === workspaceSlug) {
		return (
			<Link
				{...props}
				to="/w/$workspaceSlug/admin/practices/reviews"
				params={{ workspaceSlug }}
				search={detailSearch({ kind: "review", id: reviewId })}
			/>
		);
	}
	return (
		<Link
			{...props}
			{...detailLink(
				linkOptions({
					to: "/w/$workspaceSlug/reviews/$reviewId",
					params: { workspaceSlug, reviewId },
					search: { view },
				}),
			)}
		/>
	);
}
