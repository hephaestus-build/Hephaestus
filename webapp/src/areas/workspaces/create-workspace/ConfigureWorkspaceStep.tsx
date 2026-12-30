import { type ReactNode, useState } from "react";

import { Mark as GitLabIcon } from "@/integrations/gitlab/components/Mark";
import { GroupIcon } from "@/integrations/gitlab/scope";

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
	/** An existing workspace keeps its name and address. */
	workspaceSlug?: string;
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

export function WorkspaceDetailsFields({
	formId,
	state,
	onName,
	onSlug,
}: {
	formId?: string;
	state: Pick<WizardState, "displayName" | "workspaceSlug" | "slugManuallyEdited">;
	onName: (name: string) => void;
	onSlug: (slug: string, manual: boolean) => void;
}) {
	const [touched, setTouched] = useState<Partial<Record<keyof WorkspaceDetailsData, boolean>>>({});

	const { displayName: displayNameError, workspaceSlug: slugError } = detailErrors({
		displayName: state.displayName,
		workspaceSlug: state.workspaceSlug,
	});

	const handleDisplayNameChange = (value: string) => {
		onName(value);
		if (!state.slugManuallyEdited) {
			onSlug(generateSlug(value), false);
		}
	};

	const handleBlur = (field: keyof WorkspaceDetailsData) => {
		setTouched((prev) => ({ ...prev, [field]: true }));
	};

	return (
		<>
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
					onChange={(e) => onSlug(e.target.value, true)}
					onBlur={() => {
						onSlug(normalizeTypedSlug(state.workspaceSlug), state.slugManuallyEdited);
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
		</>
	);
}

export function ConfigureWorkspaceStep({
	formId,
	workspaceSlug,
	projects,
}: ConfigureWorkspaceStepProps) {
	const { state, dispatch } = useWizard();

	return (
		<div className="flex flex-col gap-4">
			{workspaceSlug === undefined && (
				<WorkspaceDetailsFields
					formId={formId}
					state={state}
					onName={(value) => dispatch({ type: "SET_DISPLAY_NAME", value })}
					onSlug={(value, manual) => dispatch({ type: "SET_SLUG", value, manual })}
				/>
			)}

			{projects}

			<div className="space-y-2 rounded-lg border bg-muted/50 p-3">
				<h2 id="workspace-summary-heading" className="text-sm font-medium">
					Summary
				</h2>
				<DescriptionList variant="compact" aria-labelledby="workspace-summary-heading">
					{workspaceSlug !== undefined && (
						<DescriptionListRow label="Workspace">{workspaceSlug}</DescriptionListRow>
					)}
					<DescriptionListRow label="Provider">
						<span className="inline-flex items-center gap-1.5">
							<GitLabIcon aria-hidden size={16} />
							GitLab
						</span>
					</DescriptionListRow>
					<DescriptionListRow label="Instance">{state.serverUrl}</DescriptionListRow>
					<DescriptionListRow label="Group">
						{state.selectedGroup ? (
							<span className="inline-flex max-w-full items-center gap-1.5">
								<GroupIcon className="size-4 shrink-0" aria-hidden />
								<bdi className="wrap-anywhere">{state.selectedGroup.fullPath}</bdi>
							</span>
						) : (
							"—"
						)}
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
