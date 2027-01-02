import { Link } from "@tanstack/react-router";
import { Section } from "@/components/patterns/page/Section";
import { LoadMore } from "@/components/patterns/results/LoadMore";

import type { Person } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";

import { InlineLink } from "@/components/ui/inline-link";
import type { PanelState } from "@/lib/panel-state";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";

import { AccountRows, AccountRowsLoading } from "@/modules/context/entities/people/AccountRows";

/** `refreshFailure` is set when the latest read failed, so `people` are the last known ones. */
export type WorkspaceHiddenPeopleState = PanelState<
	{ people: readonly Pick<Person, "key" | "accounts">[] } & MorePages
>;

export interface WorkspaceHiddenPeopleSettingsProps {
	workspaceSlug: string;
	state: WorkspaceHiddenPeopleState;
	/** The person being shown again, if any. */
	restoring: string | undefined;
	onShowAgain: (personKey: string) => void;
}

/**
 * The one place to show again a person without a membership whom an admin hid: they have no account
 * here to show themselves with, and no row under Members. Members and teams are shown again on the
 * page that hides them, so this names those pages instead of copying their controls.
 */
export function WorkspaceHiddenPeopleSettings({
	workspaceSlug,
	state,
	restoring,
	onShowAgain,
}: WorkspaceHiddenPeopleSettingsProps) {
	const rows =
		state.status === "ready"
			? state.people.flatMap(({ key, accounts }) =>
					accounts.slice(0, 1).map(({ reference }) => ({ id: key, reference })),
				)
			: [];
	return (
		<Section
			size="lg"
			title="Hidden people"
			description={
				<>
					Hidden nonmembers stay out of Work until you show them again. Manage members in{" "}
					<InlineLink
						render={<Link to="/w/$workspaceSlug/admin/members" params={{ workspaceSlug }} />}
					>
						Members
					</InlineLink>{" "}
					and teams and groups in{" "}
					<InlineLink render={<Link to="/w/$workspaceSlug/people" params={{ workspaceSlug }} />}>
						People
					</InlineLink>
					.
				</>
			}
		>
			{state.status === "loading" && <AccountRowsLoading label="Loading hidden people…" />}
			{state.status === "error" && (
				<QueryErrorAlert
					error={state.error}
					title="We could not load hidden people"
					onRetry={state.onRetry}
					pending={state.pending}
				/>
			)}
			{state.status === "ready" && state.refreshFailure !== undefined && (
				<QueryErrorAlert title="Hidden people may be out of date" {...state.refreshFailure} />
			)}
			{state.status === "ready" && rows.length === 0 && !state.hasMore && (
				<p className="text-sm text-muted-foreground">No hidden nonmembers.</p>
			)}
			{rows.length > 0 && (
				<AccountRows rows={rows} action="Show again" pending={restoring} onAction={onShowAgain} />
			)}
			{state.status === "ready" && <LoadMore {...state} items="more hidden people" loadOnPress />}
		</Section>
	);
}
