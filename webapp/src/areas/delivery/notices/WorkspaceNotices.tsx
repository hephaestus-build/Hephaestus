import { Link } from "@tanstack/react-router";
import { useId } from "react";

import type { ConnectionProblemTypeSchema } from "@/api/schemas.gen";
import type { WorkspaceNotice } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { InlineLink } from "@/components/ui/inline-link";
import { Item, ItemContent, ItemDescription, ItemGroup, ItemTitle } from "@/components/ui/item";
import type { PanelState } from "@/lib/panel-state";
import { DETAIL_ROUTE } from "@/lib/provider/integration-routes";
import { getProviderLabel } from "@/lib/provider/provider-labels";

type Cause = (typeof ConnectionProblemTypeSchema)["examples"][number];

const titles = {
	CREDENTIAL_UNREADABLE: (name) => `Hephaestus cannot read the stored credential for ${name}`,
	PROVIDER_SUSPENDED: (name) => `The app is suspended in ${name}`,
	PROVIDER_REFUSED: (name) => `${name} refused access to the app`,
	CREDENTIAL_REFUSED: (name) => `${name} refused access`,
	CREDENTIAL_SHARED: (name) => `Another workspace uses the same ${name} token`,
	CREDENTIAL_EXPIRING: (name) => `The ${name} token expires soon`,
	WEBHOOK_UNAVAILABLE: (name) => `Hephaestus could not confirm a webhook in ${name}`,
	WEBHOOK_AT_OTHER_ADDRESS: (name) => `A webhook in ${name} points to another address`,
	WEBHOOK_CONNECTION_ERROR: (name) => `${name} could not reach Hephaestus for a webhook`,
	WEBHOOK_HTTP_ERROR: (name) => `Hephaestus returned an error for a webhook from ${name}`,
} satisfies Record<Cause, (name: string) => string>;

interface WorkspaceNoticesProps {
	workspaceSlug: string;
	state: PanelState<{ notices: WorkspaceNotice[] }>;
}

export function WorkspaceNotices({ workspaceSlug, state }: WorkspaceNoticesProps) {
	const section = useId();
	if (state.status === "loading" || (state.status === "ready" && state.notices.length === 0)) {
		return null;
	}
	return (
		<Section id={section} title="Connection notices">
			{state.status === "error" ? (
				<QueryErrorAlert
					title="We could not load connection notices"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
					retrySubject="connection notices"
				/>
			) : (
				<ItemGroup variant="outline" render={<ul />} aria-labelledby={`${section}-title`}>
					{state.notices.map((notice) => (
						<NoticeRow
							key={`${notice.tool}-${notice.cause}`}
							notice={notice}
							workspaceSlug={workspaceSlug}
						/>
					))}
				</ItemGroup>
			)}
		</Section>
	);
}

function NoticeRow({ notice, workspaceSlug }: { notice: WorkspaceNotice; workspaceSlug: string }) {
	const name = getProviderLabel(notice.tool);
	const open = notice.closedAt === undefined;
	const title = definitionFor(titles, notice.cause, () => "Connection needs attention")(name);
	const to =
		definitionFor(DETAIL_ROUTE, notice.tool, undefined) ?? "/w/$workspaceSlug/admin/integrations";
	return (
		<Item render={<li />} variant="row">
			<ItemContent>
				<ItemTitle>
					{open ? (
						<InlineLink render={<Link to={to} params={{ workspaceSlug }} />}>{title}</InlineLink>
					) : (
						title
					)}
				</ItemTitle>
				{open && notice.tool === "SLACK" && notice.cause === "CREDENTIAL_REFUSED" && (
					<ItemDescription>
						If Slack ended access, check the deletion date in Integrations. To keep the data,
						connect the same Slack workspace before that date.
					</ItemDescription>
				)}
				<ItemDescription>
					{name} · {open ? "Opened" : "Closed"}{" "}
					<RelativeTime value={notice.closedAt ?? notice.openedAt} />
				</ItemDescription>
			</ItemContent>
		</Item>
	);
}
