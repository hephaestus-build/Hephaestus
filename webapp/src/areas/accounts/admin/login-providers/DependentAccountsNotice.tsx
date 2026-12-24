import { useId } from "react";

import type { PanelState } from "@/components/common/panel-state";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { useFocusOnLeave } from "@/components/common/use-focus-on-leave";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { formatNumber } from "@/lib/numbers";
import { ONE_TO_BELOW_SMALLEST } from "@/lib/small-counts";

export type ProviderRemoval = "disable" | "delete";

const CONSEQUENCE: Record<ProviderRemoval, string> = {
	disable: "Those accounts cannot sign in until you enable the provider again.",
	delete: "Those accounts lose their only way to sign in.",
};

/**
 * How many active accounts have no other way to sign in than the provider. The count is absent for
 * 1 to 4 accounts, as the other small counts of people are.
 */
export type DependentAccounts = PanelState<{ status: "ready"; count: number | undefined }>;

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
							{accounts.count === undefined ? ONE_TO_BELOW_SMALLEST : formatNumber(accounts.count)}{" "}
							accounts sign in only with this provider
						</AlertTitle>
						<AlertDescription>{CONSEQUENCE[removal]}</AlertDescription>
					</Alert>
				)}
			</AlertRegion>
		</div>
	);
}
