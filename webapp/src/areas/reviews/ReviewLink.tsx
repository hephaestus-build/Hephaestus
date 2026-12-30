import { Link, linkOptions } from "@tanstack/react-router";
import type { ComponentProps } from "react";
import { useDetailLink } from "@/components/patterns/details/DetailBoundary";

interface ReviewLinkProps extends Omit<ComponentProps<"a">, "href"> {
	workspaceSlug: string;
	reviewId: string;
	view?: "workspace";
}

export function ReviewLink({ workspaceSlug, reviewId, view, ...props }: ReviewLinkProps) {
	const detailLink = useDetailLink();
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
