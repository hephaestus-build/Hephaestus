import type { WorkspaceLlmUsageReport } from "@/api/types.gen";
import { purseCap } from "@/modules/ai/usage/usage-utils";
import { BudgetExhaustedAlert } from "./BudgetExhaustedAlert";
import { OrganizationLimitAlert } from "./OrganizationLimitAlert";

/** An organization limit takes precedence because a workspace cannot lift it. */
export function ModelBudgetNotices({
	workspaceSlug,
	usage,
}: {
	workspaceSlug: string;
	usage: WorkspaceLlmUsageReport;
}) {
	if (usage.organizationLimitReached) {
		return <OrganizationLimitAlert />;
	}
	const ownProvider = purseCap(usage, "OWN_PROVIDER");
	if (!ownProvider.paused && !usage.instancePaused) {
		return null;
	}
	return (
		<div className="space-y-3">
			{ownProvider.paused && (
				<BudgetExhaustedAlert
					scope="own"
					verdict={ownProvider.verdict}
					context="models"
					workspaceSlug={workspaceSlug}
				/>
			)}
			{usage.instancePaused && (
				<BudgetExhaustedAlert
					scope="shared"
					verdict={usage.instanceBudgetVerdict}
					context="models"
					workspaceSlug={workspaceSlug}
				/>
			)}
		</div>
	);
}
