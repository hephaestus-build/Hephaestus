import type { VersionWorkflow } from "@/api/types.gen";
import { formatNumber } from "@/lib/numbers";

/** What a version runs, in one line, for a before and after. */
export function workflowLabel(workflow: VersionWorkflow) {
	const pkg = workflow.workflowPackage;
	if (pkg) {
		return [
			pkg.name,
			pkg.version === undefined ? undefined : `Version ${formatNumber(pkg.version)}`,
			pkg.practiceKey,
		]
			.filter(Boolean)
			.join(" · ");
	}
	return {
		STANDARD: "Standard",
		MANUAL: "Manual review",
		GUIDE: "Guide only",
		PACKAGE: "Workflow package",
	}[workflow.kind];
}
