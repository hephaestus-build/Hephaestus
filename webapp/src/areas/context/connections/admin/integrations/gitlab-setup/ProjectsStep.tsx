import type { ReactNode } from "react";

import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { AccountRef } from "@/integrations/items/AccountRef";

import { useWizard, type WizardState } from "./wizard-context";

/** How the summary states the project choice. */
function projectSummary(scope: WizardState["projectScope"], selected: number): string {
	if (scope === "ALL") {
		return "All projects";
	}
	return selected === 1 ? "1 selected project" : `${selected} selected projects`;
}

export interface ProjectsStepProps {
	/** The choice of the group's projects to monitor, which reads the group's projects itself. */
	projects: ReactNode;
}

export function ProjectsStep({ projects }: ProjectsStepProps) {
	const { state } = useWizard();

	return (
		<div className="flex flex-col gap-4">
			{projects}

			<div className="space-y-2 rounded-lg border bg-muted/50 p-3">
				<h3 id="connection-summary-heading" className="text-sm font-medium">
					Summary
				</h3>
				<DescriptionList variant="compact" aria-labelledby="connection-summary-heading">
					<DescriptionListRow label="Server">{state.serverUrl}</DescriptionListRow>
					<DescriptionListRow label="Group">
						{state.selectedGroup ? (
							<AccountRef provider="GITLAB" kind="group" name={state.selectedGroup.fullPath} />
						) : (
							"—"
						)}
					</DescriptionListRow>
					<DescriptionListRow label="Projects">
						{projectSummary(state.projectScope, state.selectedProjectIds.length)}
					</DescriptionListRow>
					<DescriptionListRow label="Token owner">
						{state.tokenValidationResult ? (
							<AccountRef provider="GITLAB" name={state.tokenValidationResult.username} />
						) : (
							"—"
						)}
					</DescriptionListRow>
				</DescriptionList>
			</div>
		</div>
	);
}
