import { Link, linkOptions, useMatch } from "@tanstack/react-router";
import type { ComponentProps } from "react";
import { useDetailLink } from "@/components/patterns/details/DetailBoundary";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";

interface ReviewLinkProps extends Omit<ComponentProps<"a">, "href"> {
	workspaceSlug: string;
	reviewId: string;
	view?: "workspace";
}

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
