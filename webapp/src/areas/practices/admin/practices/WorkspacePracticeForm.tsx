import { Link } from "@tanstack/react-router";
import { type ReactNode, useState } from "react";
import { currentDefinition } from "@/lib/practice-definition";

import { cn } from "cn";
import type {
	CreatePracticeRequest,
	Practice,
	PracticeDefinitionOptions,
	PracticeGroup,
	UpdatePracticeRequest,
} from "@/api/types.gen";
import {
	PracticeDefinitionForm,
	type PracticeDefinitionValue,
} from "@/areas/practices/admin/practice-editor/PracticeDefinitionForm";
import { buttonVariants } from "@/components/ui/button";
import { Separator } from "@/components/ui/separator";

interface PracticeFormCreateProps {
	mode: "create";
	workspaceSlug: string;
	groups: PracticeGroup[];
	/** Rejects when the save failed, which is what keeps the unsaved-changes guard honest. */
	onSubmit: (request: CreatePracticeRequest) => void | Promise<void>;
	pending: boolean;
	definitionOptions: PracticeDefinitionOptions;
	initialData?: never;
	notice?: never;
}

interface PracticeFormEditProps {
	mode: "edit";
	lockGroup?: boolean;
	workspaceSlug: string;
	initialData: Practice;
	groups: PracticeGroup[];
	/**
	 * The complete definition, pinned to the version it was edited from, and the group the form
	 * chose, to save together.
	 * Rejects when the save failed, which is what keeps the unsaved-changes guard honest.
	 */
	onSubmit: (request: UpdatePracticeRequest, groupSlug?: string | null) => void | Promise<void>;
	pending: boolean;
	definitionOptions: PracticeDefinitionOptions;
	notice?: ReactNode;
}

interface PracticeFormHostProps {
	cancel: ReactNode;
	/** The host’s alert for a failed refresh while the draft stays open. */
	refreshAlert?: ReactNode;
}

export type WorkspacePracticeFormProps = (PracticeFormCreateProps | PracticeFormEditProps) &
	PracticeFormHostProps;

function asDefinitionValue(practice: Practice): PracticeDefinitionValue {
	return {
		slug: practice.slug,
		kind: practice.kind,
		groupSlug: practice.groupSlug,
		definition: currentDefinition(practice),
	};
}

export function WorkspacePracticeForm(props: WorkspacePracticeFormProps) {
	if (props.mode === "edit") {
		return <EditPracticeForm {...props} />;
	}
	const { groups, pending, definitionOptions, cancel, refreshAlert, onSubmit } = props;
	return (
		<PracticeDefinitionForm
			beforeFields={refreshAlert}
			mode="create"
			groups={groups}
			pending={pending}
			definitionOptions={definitionOptions}
			cancelAction={cancel}
			// Preserve a void return; the unsaved-changes guard tracks only an actual save promise.
			onSubmit={({ slug, kind, groupSlug, definition }): void | Promise<void> =>
				onSubmit({ slug, kind, groupSlug, definition, position: null })
			}
		/>
	);
}

function EditPracticeForm({
	workspaceSlug,
	groups,
	pending,
	definitionOptions,
	cancel,
	refreshAlert,
	initialData: practice,
	onSubmit,
	notice,
	lockGroup,
}: PracticeFormEditProps & PracticeFormHostProps) {
	// Pin saves to the version that seeded the draft so background refreshes cannot overwrite newer edits.
	const [seeded] = useState(practice);
	return (
		<PracticeDefinitionForm
			mode="edit"
			lockGroup={lockGroup}
			initialData={asDefinitionValue(seeded)}
			groups={groups}
			pending={pending}
			definitionOptions={definitionOptions}
			cancelAction={cancel}
			beforeFields={
				<>
					{refreshAlert}
					{notice}
					{currentDefinition(seeded).script !== null && (
						<p className="max-w-2xl text-sm text-muted-foreground">
							Saving these changes leaves the old script out of the new version. The old version
							keeps it.
						</p>
					)}
				</>
			}
			afterFields={
				<>
					<Separator />
					<section className="space-y-4">
						<div>
							<h2 className="text-lg font-semibold">What the reviews recorded</h2>
							<p className="text-sm text-muted-foreground">
								How its observations turned out and what feedback cited them, with the observations
								most worth acting on. Saving keeps them: the change becomes version{" "}
								{seeded.currentVersion.number + 1}.
							</p>
						</div>
						<Link
							to="/w/$workspaceSlug/admin/practices/reviews/results"
							params={{ workspaceSlug }}
							search={{ practiceSlug: [practice.slug] }}
							className={cn(buttonVariants({ variant: "outline" }), "w-full sm:w-auto")}
						>
							See review outcomes
						</Link>
					</section>
				</>
			}
			onSubmit={({ groupSlug, definition }): void | Promise<void> =>
				onSubmit(
					{ definition, expectedVersionId: seeded.currentVersion.id },
					groupSlug === seeded.groupSlug ? undefined : groupSlug,
				)
			}
		/>
	);
}
