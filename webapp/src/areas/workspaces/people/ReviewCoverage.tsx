import { Link } from "@tanstack/react-router";
import type { MemberReviewActivity, MemberWork, UserInfo } from "@/api/types.gen";
import { reviewLevel } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { type ActivityPeriod, periodSearch } from "@/areas/work/activity/activity-period";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import { PeopleLink } from "@/components/patterns/details/PeopleLink";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { OWN_REVIEW_STATUS_DEFS } from "@/components/practice-vocabulary/review-status-defs";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { accountName } from "@/lib/account-name";
import { formatDateTime } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";

export type ReviewCoverageState = PanelState<{ members: readonly MemberReviewActivity[] }>;

export function ReviewCoverage({
	workspaceSlug,
	state,
	period,
}: {
	workspaceSlug: string;
	state: ReviewCoverageState;
	period?: ActivityPeriod;
}) {
	if (state.status === "error") {
		return <QueryErrorAlert title="Couldn’t load reviews of members’ work" {...state} />;
	}
	if (state.status === "loading") {
		return <Skeleton className="h-8 w-64" />;
	}
	const missing = state.members
		.filter((row) => row.reviews.length === 0)
		.sort((a, b) => accountName(a.account).localeCompare(accountName(b.account)));
	if (missing.length === 0) {
		return null;
	}
	return (
		<Collapsible>
			<CollapsibleSummary>
				No reviews in this period{" "}
				<span className="text-muted-foreground tabular-nums">{formatNumber(missing.length)}</span>
			</CollapsibleSummary>
			<CollapsibleContent>
				<ul className="grid gap-3 py-3 sm:grid-cols-2 lg:grid-cols-3">
					{missing.map(({ account }) => (
						<li key={account.id}>
							<PeopleLink
								subject={{
									kind: "person",
									name: accountName(account),
									avatarUrl: account.avatarUrl,
								}}
								render={
									<Link
										to="/w/$workspaceSlug/people/$personId"
										params={{ workspaceSlug, personId: account.id }}
										search={period && periodSearch(period)}
									/>
								}
							/>
						</li>
					))}
				</ul>
			</CollapsibleContent>
		</Collapsible>
	);
}

export function teamReviews(
	members: readonly UserInfo[],
	work: readonly MemberWork[],
	coverage: readonly MemberReviewActivity[],
) {
	const ids = new Set(members.map((person) => person.id));
	const accounts = new Set(
		work.filter((person) => ids.has(person.userId)).map((row) => row.accountId),
	);
	type Attempt = MemberReviewActivity["reviews"][number] & { names: string[] };
	const reviews = new Map<string, Attempt>();
	for (const member of coverage) {
		if (!accounts.has(member.account.id)) {
			continue;
		}
		for (const review of member.reviews) {
			const { reviewId } = review;
			const row: Attempt = reviews.get(reviewId) ?? { ...review, names: [] };
			row.names.push(accountName(member.account));
			reviews.set(reviewId, row);
		}
	}
	return [...reviews].sort(([, a], [, b]) => b.createdAt.getTime() - a.createdAt.getTime());
}

export function TeamReviews({
	workspaceSlug,
	reviews,
}: {
	workspaceSlug: string;
	reviews: ReturnType<typeof teamReviews>;
}) {
	if (reviews.length === 0) {
		return <span className="text-sm text-muted-foreground">No reviews</span>;
	}
	return (
		<Collapsible>
			<CollapsibleSummary>
				{formatNumber(reviews.length)} {reviews.length === 1 ? "review" : "reviews"}
			</CollapsibleSummary>
			<CollapsibleContent>
				<ul className="max-h-64 space-y-3 overflow-y-auto p-1">
					{reviews.map(([reviewId, { createdAt, names, status, item }]) => (
						<li key={reviewId} className="grid gap-1">
							<InlineLink
								render={
									<Link
										to="/w/$workspaceSlug/admin/practices/reviews"
										params={{ workspaceSlug }}
										search={detailSearch(reviewLevel(reviewId))}
									/>
								}
							>
								{item?.title ?? item?.label ?? "Unavailable work"}
							</InlineLink>
							<span className="text-xs text-muted-foreground">
								{names.join(", ")}
								<br />
								{definitionFor(OWN_REVIEW_STATUS_DEFS, status).label} · {formatDateTime(createdAt)}
							</span>
						</li>
					))}
				</ul>
			</CollapsibleContent>
		</Collapsible>
	);
}
