import type { VisibleReference } from "@/api/types.gen";
import { Section } from "@/components/patterns/page/Section";
import { LoadMore } from "@/components/patterns/results/LoadMore";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { setupByProvider } from "@/domain/integrations/setup";
import type { PanelState } from "@/lib/panel-state";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";

import { AccountRows, AccountRowsLoading } from "@/modules/context/entities/people/AccountRows";

const botSources = [...setupByProvider.values()]
	.flatMap(({ scm }) => (scm ? [scm.name] : []))
	.join(" or ");

export interface AutomationAccount {
	personKey: string;
	accountKey: string;
	reference: VisibleReference;
}

/** `refreshFailure` is set when the latest read failed, so `accounts` are the last known ones. */
export type WorkspaceAutomationAccountsState = PanelState<
	{ accounts: readonly AutomationAccount[] } & MorePages
>;

export interface WorkspaceAutomationAccountsSettingsProps {
	state: WorkspaceAutomationAccountsState;
	/** The key of the account that is being counted as a person, if any. */
	restoring: string | undefined;
	onCountAsPerson: (account: AutomationAccount) => void;
}

/**
 * The way back for an account that an admin marked as automation: it leaves the list of people, so
 * its mark is taken back here. An account that its tool calls automated is not listed.
 */
export function WorkspaceAutomationAccountsSettings({
	state,
	restoring,
	onCountAsPerson,
}: WorkspaceAutomationAccountsSettingsProps) {
	const accounts = state.status === "ready" ? state.accounts : [];
	// A page can hold only accounts that a tool names, so the list is empty only at its end.
	const reading = state.status === "ready" && accounts.length === 0 && state.hasMore;
	return (
		<Section
			size="lg"
			title="Accounts counted as automation"
			description={`An admin marked these accounts as automation, so their people are not in the People list. Bot accounts of ${botSources} are not listed here.`}
		>
			{(state.status === "loading" || (reading && state.loadMoreError === undefined)) && (
				<AccountRowsLoading label="Loading accounts…" />
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					error={state.error}
					title="We could not load these accounts"
					onRetry={state.onRetry}
					pending={state.pending}
				/>
			)}
			{state.status === "ready" && state.refreshFailure !== undefined && (
				<QueryErrorAlert title="These accounts may be out of date" {...state.refreshFailure} />
			)}
			{state.status === "ready" && accounts.length === 0 && !state.hasMore && (
				<p className="text-sm text-muted-foreground">
					No accounts that you can open are counted as automation.
				</p>
			)}
			{accounts.length > 0 && (
				<AccountRows
					rows={accounts.map((account) => ({
						id: account.accountKey,
						reference: account.reference,
					}))}
					action="Count as a person"
					pending={restoring}
					onAction={(id) => {
						const account = accounts.find((each) => each.accountKey === id);
						if (account) {
							onCountAsPerson(account);
						}
					}}
				/>
			)}
			{state.status === "ready" && (!reading || state.loadMoreError !== undefined) && (
				<LoadMore {...state} items="more accounts" loadOnPress />
			)}
		</Section>
	);
}
