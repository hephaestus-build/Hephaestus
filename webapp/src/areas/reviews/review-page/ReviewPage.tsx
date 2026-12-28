import type { ReactElement, ReactNode } from "react";

import type { ItemRef, ReviewRef } from "@/api/types.gen";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { REVIEW_ORIGIN_DEFS } from "@/components/practice-vocabulary/review-origin-defs";
import { REVIEW_STATUS_DEFS } from "@/components/practice-vocabulary/review-status-defs";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { formatCalendarDate, formatDateTime } from "@/lib/dates";
import { itemName } from "@/lib/item-kinds";
import type { PanelState } from "@/lib/panel-state";

export interface ReviewPageProps {
	state:
		| { status: "locked" }
		| PanelState<{
				item?: ItemRef;
				reviewStatus: ReviewRef["status"];
				createdAt: Date;
				origin?: ReviewRef["origin"];
				practices?: ReactNode;
				feedback?: ReactNode;
		  }>;
	back: ReactNode;
	work?: ReactElement;
	actions?: ReactElement;
	admin?: ReactNode;
}

export function ReviewPage({ state, back, work, actions, admin }: ReviewPageProps) {
	const ready = state.status === "ready" ? state : undefined;
	const item = ready?.item;
	const title = item?.title ?? item?.label ?? "Review";
	return (
		<PageLayout width="focused">
			<PageHeader
				title={title}
				back={back}
				actions={actions}
				status={
					ready && <StatusBadge def={definitionFor(REVIEW_STATUS_DEFS, ready.reviewStatus)} />
				}
				description={
					ready && (
						<div className="flex flex-wrap gap-x-3 gap-y-1">
							{item?.title !== undefined && work && (
								<InlineLink render={work}>{itemName(item)}</InlineLink>
							)}
							<time dateTime={ready.createdAt.toISOString()}>
								{item === undefined
									? formatCalendarDate(ready.createdAt)
									: formatDateTime(ready.createdAt)}
							</time>
							{ready.origin !== undefined && definitionFor(REVIEW_ORIGIN_DEFS, ready.origin).label}
						</div>
					)
				}
			/>
			{state.status === "loading" && (
				<div aria-busy="true" className="space-y-2">
					<span className="sr-only">Loading review…</span>
					<Skeleton className="h-14 w-full" />
					<Skeleton className="h-14 w-full" />
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert {...state} title="We could not load the review" />
			)}
			{ready?.practices !== undefined && <Section title="Practices">{ready.practices}</Section>}
			{ready?.feedback !== undefined && <Section title="Feedback">{ready.feedback}</Section>}
			{admin}
		</PageLayout>
	);
}
