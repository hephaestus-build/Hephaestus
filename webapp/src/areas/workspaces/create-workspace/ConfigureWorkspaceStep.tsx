import { type ReactNode, useState } from "react";

import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { hasText } from "@/lib/text";

import { normalizeTypedSlug, type WorkspaceDetailsData, workspaceDetailsSchema } from "./schemas";
import { generateSlug } from "./slug-utils";
import { useWizard, type WizardState } from "./wizard-context";

const DETAIL_FIELDS = [
	"displayName",
	"workspaceSlug",
] as const satisfies readonly (keyof WorkspaceDetailsData)[];

/** How the summary states the project choice. */
function projectSummary(scope: WizardState["projectScope"], selected: number): string {
	if (scope === "ALL") {
		return "All projects";
	}
	return selected === 1 ? "1 selected project" : `${selected} selected projects`;
}

export interface ConfigureWorkspaceStepProps {
	/**
	 * The `id` of the form that Enter in the name or slug field submits. The project search is a form
	 * of its own, so this form sits outside the fields rather than around them.
	 */
	formId?: string;
	/** The choice of the group's projects to monitor, which reads the group's projects itself. */
	projects: ReactNode;
}

/** The first problem with each field, in the order the schema checks them. */
function detailErrors(
	details: WorkspaceDetailsData,
): Partial<Record<keyof WorkspaceDetailsData, string>> {
	const result = workspaceDetailsSchema.safeParse(details);
	const errors: Partial<Record<keyof WorkspaceDetailsData, string>> = {};
	for (const issue of result.error?.issues ?? []) {
		const field = DETAIL_FIELDS.find((candidate) => candidate === issue.path[0]);
		if (field && errors[field] === undefined) {
			errors[field] = issue.message;
		}
	}
	return errors;
}

export function ConfigureWorkspaceStep({ formId, projects }: ConfigureWorkspaceStepProps) {
	const { state, dispatch } = useWizard();
	const [touched, setTouched] = useState<Partial<Record<keyof WorkspaceDetailsData, boolean>>>({});

	const { displayName: displayNameError, workspaceSlug: slugError } = detailErrors({
		displayName: state.displayName,
		workspaceSlug: state.workspaceSlug,
	});

	const handleDisplayNameChange = (value: string) => {
		dispatch({ type: "SET_DISPLAY_NAME", value });
		if (!state.slugManuallyEdited) {
			dispatch({ type: "SET_SLUG", value: generateSlug(value), manual: false });
		}
	};

	const handleBlur = (field: keyof WorkspaceDetailsData) => {
		setTouched((prev) => ({ ...prev, [field]: true }));
	};

	return (
		<div className="flex flex-col gap-4">
			<Field invalid={touched.displayName === true ? hasText(displayNameError) : undefined}>
				<FieldLabel>Display name</FieldLabel>
				<Input
					form={formId}
					placeholder="My workspace"
					value={state.displayName}
					onChange={(e) => handleDisplayNameChange(e.target.value)}
					onBlur={() => handleBlur("displayName")}
					required
					ref={(control) => control?.setCustomValidity(displayNameError ?? "")}
				/>
				<FieldDescription>The name shown in navigation and headers.</FieldDescription>
				<FieldError>{displayNameError}</FieldError>
			</Field>

			<Field invalid={touched.workspaceSlug === true ? hasText(slugError) : undefined}>
				<FieldLabel>Short name</FieldLabel>
				<Input
					form={formId}
					placeholder="my-workspace"
					required
					ref={(control) => control?.setCustomValidity(slugError ?? "")}
					value={state.workspaceSlug}
					onChange={(e) => dispatch({ type: "SET_SLUG", value: e.target.value, manual: true })}
					onBlur={() => {
						dispatch({
							type: "SET_SLUG",
							value: normalizeTypedSlug(state.workspaceSlug),
							manual: state.slugManuallyEdited,
						});
						handleBlur("workspaceSlug");
					}}
				/>
				<FieldDescription>
					{hasText(state.workspaceSlug) ? (
						<>
							Used in URLs: /w/<strong>{normalizeTypedSlug(state.workspaceSlug)}</strong>
						</>
					) : (
						"Used in URLs, such as /w/my-workspace."
					)}
				</FieldDescription>
				<FieldError>{slugError}</FieldError>
			</Field>

			{projects}

			<div className="space-y-2 rounded-lg border bg-muted/30 p-3">
				<h2 id="workspace-summary-heading" className="text-sm font-medium">
					Summary
				</h2>
				<DescriptionList variant="compact" aria-labelledby="workspace-summary-heading">
					<DescriptionListRow label="Provider">GitLab</DescriptionListRow>
					<DescriptionListRow label="Instance">{state.serverUrl}</DescriptionListRow>
					<DescriptionListRow label="Group">
						{state.selectedGroup?.fullPath ?? "—"}
					</DescriptionListRow>
					<DescriptionListRow label="Projects">
						{projectSummary(state.projectScope, state.selectedProjectIds.length)}
					</DescriptionListRow>
					<DescriptionListRow label="Token owner">
						{state.tokenValidationResult?.username ?? "—"}
					</DescriptionListRow>
				</DescriptionList>
			</div>
		</div>
	);
}
