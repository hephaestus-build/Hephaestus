import { useState } from "react";

import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { hasText } from "@/lib/text";

import { normalizeTypedSlug, type WorkspaceDetailsData, workspaceDetailsSchema } from "./schemas";
import { generateSlug } from "./slug-utils";

const DETAIL_FIELDS = [
	"displayName",
	"workspaceSlug",
] as const satisfies readonly (keyof WorkspaceDetailsData)[];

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
	state,
	onName,
	onSlug,
}: {
	state: WorkspaceDetailsData & { slugManuallyEdited: boolean };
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
