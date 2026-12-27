import { Link } from "@tanstack/react-router";
import { useId } from "react";

import type { WorkspaceNotice } from "@/api/types.gen";
import { connectionProblemCopy } from "@/areas/connections/admin/integrations/connection-problem-copy";
import { InlineLink } from "@/components/common/InlineLink";
import type { PanelState } from "@/components/common/panel-state";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { RelativeTime } from "@/components/common/RelativeTime";
import { Item, ItemContent, ItemDescription, ItemTitle } from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { getProviderLabel } from "@/lib/provider/provider-labels";

interface WorkspaceNoticesProps {
	workspaceSlug: string;
	state: PanelState<{ notices: WorkspaceNotice[] }>;
}

export function WorkspaceNotices({ workspaceSlug, state }: WorkspaceNoticesProps) {
	const heading = useId();
	return (
		<section aria-labelledby={heading} className="space-y-3">
			<h2 id={heading} className="text-lg font-semibold">
				Connection notices
			</h2>
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load connection notices"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
					retrySubject="connection notices"
				/>
			)}
			{state.status === "loading" && (
				<div aria-busy="true" className="space-y-2">
					<Skeleton className="h-5 w-2/3" />
					<Skeleton className="h-4 w-1/3" />
				</div>
			)}
			{state.status === "ready" && state.notices.length === 0 && (
				<p className="text-sm text-muted-foreground">No connection notices yet.</p>
			)}
			{state.status === "ready" && state.notices.length > 0 && (
				<ul aria-labelledby={heading} className="rounded-xl border bg-card">
					{state.notices.map((notice) => (
						<NoticeRow
							key={`${notice.tool}-${notice.cause}`}
							notice={notice}
							workspaceSlug={workspaceSlug}
						/>
					))}
				</ul>
			)}
		</section>
	);
}

function NoticeRow({ notice, workspaceSlug }: { notice: WorkspaceNotice; workspaceSlug: string }) {
	const name = getProviderLabel(notice.tool);
	const open = notice.closedAt === undefined;
	const copy = connectionProblemCopy(
		{ type: notice.cause, action: notice.action },
		notice.tool,
		name,
	);
	return (
		<Item render={<li />} variant="row">
			<ItemContent>
				<ItemTitle>
					{open ? (
						<InlineLink
							render={<Link to="/w/$workspaceSlug/admin/integrations" params={{ workspaceSlug }} />}
						>
							{copy.title}
						</InlineLink>
					) : (
						<>Resolved “{copy.title}”</>
					)}
				</ItemTitle>
				{open && <ItemDescription>{copy.repair}</ItemDescription>}
				<ItemDescription>
					{name} · {open ? "Opened" : "Closed"}{" "}
					<RelativeTime value={notice.closedAt ?? notice.openedAt} />
				</ItemDescription>
			</ItemContent>
		</Item>
	);
}
