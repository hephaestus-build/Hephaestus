import type { AdminWorkspaceDetails } from "@/api/types.gen";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { formatCapUsd, formatCostUsd } from "@/lib/money";

import { CAP_STATE_DEFS } from "@/areas/ai-models/vocabulary/cap-state-defs";
import { CapMeter } from "./CapMeter";
import { formatMonthLabel, purseCap, unchosenState, unmeasuredSpendText } from "./usage-utils";

export function AdminWorkspaceBudget({ details }: { details: AdminWorkspaceDetails }) {
	const shared = purseCap(details.usage, "SHARED");
	const own = purseCap(details.usage, "OWN_PROVIDER");
	const choice = unchosenState(shared.choice);
	const unmeasured = unmeasuredSpendText(details.usage.instanceUnmeasured);
	const budgetWithoutAmount =
		choice === null ? "No limit" : <StatusBadge def={CAP_STATE_DEFS.SHARED[choice]} />;
	return (
		<DescriptionList>
			<DescriptionListRow label={`Confirmed spend · ${formatMonthLabel(details.month)}`}>
				<div className="space-y-1">
					<p className="tabular-nums">{formatCostUsd(shared.spendUsd)}</p>
					{unmeasured != null && <p className="text-xs text-muted-foreground">{unmeasured}</p>}
					{shared.verdict === "UNVERIFIABLE" && (
						<StatusBadge def={CAP_STATE_DEFS.SHARED.UNPRICED} />
					)}
				</div>
			</DescriptionListRow>
			<DescriptionListRow label="Monthly budget">
				<div className="space-y-2">
					{shared.capUsd === undefined ? (
						budgetWithoutAmount
					) : (
						<>
							<p className="tabular-nums">{formatCapUsd(shared.capUsd)}</p>
							<CapMeter
								label="Shared-model budget used"
								capUsd={shared.capUsd}
								spendUsd={shared.spendUsd}
								paused={shared.paused}
							/>
						</>
					)}
					{shared.paused && <StatusBadge def={CAP_STATE_DEFS.SHARED.PAUSED} />}
				</div>
			</DescriptionListRow>
			{details.usage.ownProviderInUse && (
				<DescriptionListRow label="Own-provider spend">
					{formatCostUsd(own.spendUsd)}
				</DescriptionListRow>
			)}
		</DescriptionList>
	);
}
