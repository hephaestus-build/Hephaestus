import { lazyRouteComponent } from "@tanstack/react-router";
import { z } from "zod";
import type { WorkspaceListItem } from "@/api/types.gen";
import type { DetailAddress, DetailView } from "@/components/patterns/details/DetailBoundary";
import { stackInSearch } from "@/components/patterns/details/drawer/detail-stack";
import { reviewSearch, validPracticeSlug } from "./-detail-address";
import { personActivityScope, personActivitySearch } from "./-person-activity-address";

export const WorkItem = lazyRouteComponent(async () => import("./-WorkItem"), "WorkItem");
const PracticeRead = lazyRouteComponent(async () => import("./-PracticeDetail"), "PracticeRead");
const ReviewDetailContent = lazyRouteComponent(
	async () => import("./-review-detail"),
	"ReviewDetailContent",
);
const PersonActivityContent = lazyRouteComponent(
	async () => import("./-PersonActivity"),
	"PersonActivityContent",
);

export function personActivityDetail(
	workspace: WorkspaceListItem,
	address: { pathname: string; search: Record<string, unknown> },
) {
	const prefix = `/w/${encodeURIComponent(workspace.workspaceSlug)}/people/`;
	if (
		workspace.status === "SUSPENDED" ||
		!address.pathname.startsWith(prefix) ||
		address.search.settings !== undefined ||
		stackInSearch(address.search.detail).length > 0
	) {
		return;
	}
	const search = personActivitySearch.safeParse(address.search);
	const scope = search.success
		? personActivityScope(workspace, address.pathname.slice(prefix.length), search.data)
		: undefined;
	if (!scope) {
		return;
	}
	return { title: "Person", content: <PersonActivityContent scope={scope} level={3} /> };
}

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
		(!address.hash.startsWith("result-") || !z.guid().safeParse(address.hash.slice(7)).success)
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
