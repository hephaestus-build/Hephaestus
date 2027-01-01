import { lazyRouteComponent } from "@tanstack/react-router";
import { z } from "zod";
import type { DetailAddress, DetailView } from "@/components/patterns/details/detail-destination";
import { reviewSearch, validPracticeSlug } from "./-detail-address";

export const WorkItem = lazyRouteComponent(async () => import("./-WorkItem"), "WorkItem");
const PracticeRead = lazyRouteComponent(async () => import("./-PracticeDetail"), "PracticeRead");
const ReviewDetailContent = lazyRouteComponent(
	async () => import("./-review-detail"),
	"ReviewDetailContent",
);

export function practiceDetail(
	address: DetailAddress,
	workspaceSlug: string,
	practicesEnabled: boolean,
): DetailView | undefined {
	const prefix = `/w/${encodeURIComponent(workspaceSlug)}/practices/`;
	if (
		!practicesEnabled ||
		!address.pathname.startsWith(prefix) ||
		address.hash !== "" ||
		Object.keys(address.search).length > 0
	) {
		return;
	}
	const practiceSlug = address.pathname.slice(prefix.length);
	if (!validPracticeSlug(practiceSlug)) {
		return;
	}
	return {
		title: "Practice",
		content: <PracticeRead workspaceSlug={workspaceSlug} practiceSlug={practiceSlug} />,
	};
}

export function reviewDetail(
	address: DetailAddress,
	workspaceSlug: string,
	isAdmin: boolean,
): DetailView | undefined {
	const prefix = `/w/${encodeURIComponent(workspaceSlug)}/reviews/`;
	if (!address.pathname.startsWith(prefix)) {
		return;
	}
	if (
		address.hash !== "" &&
		(!address.hash.startsWith("check-") ||
			!z.guid().safeParse(address.hash.slice("check-".length)).success)
	) {
		return;
	}
	const id = z.guid().safeParse(address.pathname.slice(prefix.length));
	const search = reviewSearch.strict().safeParse(address.search);
	if (!id.success || !search.success || (search.data.view === "workspace" && !isAdmin)) {
		return;
	}
	return {
		title: "Review",
		content: (
			<ReviewDetailContent
				workspaceSlug={workspaceSlug}
				reviewId={id.data}
				view={search.data.view}
			/>
		),
	};
}
