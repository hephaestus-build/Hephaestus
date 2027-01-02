import { useId } from "react";

import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";

export type ProviderRemoval = "disable" | "delete";

const CONSEQUENCE: Record<ProviderRemoval, { one: string; many: string }> = {
	disable: {
		one: "This account cannot sign in until you enable the provider again.",
		many: "Those accounts cannot sign in until you enable the provider again.",
	},
	delete: {
		one: "This account loses its only way to sign in.",
		many: "Those accounts lose their only way to sign in.",
	},
};

/** How many active accounts have no other way to sign in than the provider. */
export type DependentAccounts = PanelState<{ status: "ready"; count: number }>;

/**
 * What a confirmation says about the accounts that lose their only way to sign in. A count that is
 * still loading or that failed says so: it never reads as no accounts.
 */
export function DependentAccountsNotice({
	accounts,
	removal,
}: {
	accounts: DependentAccounts;
	removal: ProviderRemoval;
}) {
	const id = useId();
	const keepFocusHere = useFocusOnLeave(id);
	return (
		<div id={id} tabIndex={-1} className="focus-visible:outline-hidden">
			<AlertRegion>
				{accounts.status === "loading" && (
					<p className="text-sm text-muted-foreground">
						Counting the accounts that sign in only with this provider…
					</p>
				)}
				{accounts.status === "error" && (
					<QueryErrorAlert
						error={accounts.error}
						title="We could not count the accounts that sign in only with this provider"
						pending={accounts.pending}
						onRetry={accounts.onRetry}
						retryRef={keepFocusHere}
					/>
				)}
				{accounts.status === "ready" && accounts.count === 0 && (
					<p className="text-sm text-muted-foreground">
						No account signs in only with this provider.
					</p>
				)}
				{accounts.status === "ready" && accounts.count !== 0 && (
					<Alert variant="warning">
						<AlertTitle>
							{accounts.count === 1
								? "1 account signs in"
								: `${formatNumber(accounts.count)} accounts sign in`}{" "}
							only with this provider
						</AlertTitle>
						<AlertDescription>
							{CONSEQUENCE[removal][accounts.count === 1 ? "one" : "many"]}
						</AlertDescription>
					</Alert>
				)}
			</AlertRegion>
		</div>
	);
}
