import type { WorkflowPackage, ReviewedByKind } from "@/api/types.gen";

export function describeCatalogWorkflow(
	pkg: WorkflowPackage | null | undefined,
	reviewer: ReviewedByKind = "HEPHAESTUS",
) {
	if (pkg) {
		return [pkg.name, pkg.steps.join(" → ")].filter(Boolean).join(" · ");
	}
	return { HEPHAESTUS: "Standard", PEOPLE: "Manual review", NOBODY: "Guide only" }[reviewer];
}
