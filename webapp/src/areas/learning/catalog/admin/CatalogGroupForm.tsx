import { RotateCcw } from "lucide-react";
import { useState } from "react";
import { flushSync } from "react-dom";

import type { CatalogGroup, CatalogGroupInput } from "@/api/types.gen";
import { generateSlug, isValidSlug } from "@/areas/learning/material/admin/constants";
import { GroupVisualPicker } from "@/areas/learning/material/admin/GroupVisualPicker";
import { ConfirmDialogContent } from "@/components/patterns/forms/ConfirmDialog";
import { focusFormError, type FormError } from "@/components/patterns/forms/form-error";
import { FormErrorSummary } from "@/components/patterns/forms/FormErrorSummary";
import { useUnsavedChanges } from "@/components/patterns/forms/use-unsaved-changes";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { AlertDialog } from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import { DrawerBody, DrawerFooter } from "@/components/ui/drawer";
import { Field, FieldDescription, FieldError, FieldGroup, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import { equalDraftValues } from "@/lib/equal-draft-values";

import { type CatalogWrite, canUseHephaestusVersion } from "./catalog-entry-state";
import { groupVersionFields } from "./hephaestus-version-fields";
import { HephaestusVersionPanel } from "./HephaestusVersionPanel";

/** A group as the form submits it; the host decides where it is placed. */
export type CatalogGroupFormValue = Omit<CatalogGroupInput, "position">;

interface FormState {
	slug: string;
	name: string;
	description: string;
	icon: string | null;
	color: string | null;
}

interface CatalogGroupFormBaseProps {
	pending?: CatalogWrite;
	conflict?: boolean;
	onContinueWithDraft?: () => void;
	onUseHephaestusVersion?: () => void;
	onKeepCurrentDefinition?: () => void;
	onSubmit: (value: CatalogGroupFormValue) => void;
	/** The host’s alert for a failed refresh while the draft stays open. */
	refreshAlert?: React.ReactNode;
	/** What "leave without saving" does. The host owns it, because only the host knows where back is. */
	cancel: React.ReactNode;
}

export type CatalogGroupFormProps = CatalogGroupFormBaseProps &
	({ mode: "create"; group?: never } | { mode: "edit"; group: CatalogGroup });

const SUBMIT_LABELS = {
	create: { idle: "Create group", pending: "Creating…" },
	edit: { idle: "Save changes", pending: "Saving…" },
} as const;

function initialState(group?: CatalogGroup): FormState {
	return {
		slug: group?.slug ?? "",
		name: group?.name ?? "",
		description: group?.description ?? "",
		icon: group?.icon ?? null,
		color: group?.color ?? null,
	};
}

export function CatalogGroupForm(props: CatalogGroupFormProps) {
	const {
		mode,
		pending,
		conflict,
		onContinueWithDraft,
		onUseHephaestusVersion,
		cancel,
		group,
		onKeepCurrentDefinition,
		onSubmit,
		refreshAlert,
	} = props;
	const [resetOpen, setResetOpen] = useState(false);
	const [form, setForm] = useState<FormState>(() => initialState(group));
	const [refusals, setRefusals] = useState(0);
	const formDisabled = pending !== undefined;
	// Compare values independent of object key order.
	const unsavedChanges = useUnsavedChanges({
		isDirty: !equalDraftValues(form, initialState(group)),
		disabled: formDisabled,
	});

	const slugWasEdited = mode === "create" && form.slug !== generateSlug(form.name);
	const handleNameChange = (name: string) => {
		setForm((previous) => {
			const edited = mode === "create" && previous.slug !== generateSlug(previous.name);
			return { ...previous, name, ...(edited ? {} : { slug: generateSlug(name) }) };
		});
	};

	const nameError = form.name.trim().length < 3 ? "Enter a name of at least 3 characters." : "";
	const slugError =
		mode === "create" && !isValidSlug(form.slug)
			? "Enter an identifier of 3–64 lowercase letters, numbers and single hyphens."
			: "";
	const errorSummary: FormError[] = [];
	if (nameError) {
		errorSummary.push({ fieldId: "group-name", message: nameError });
	}
	if (slugError) {
		errorSummary.push({ fieldId: "group-slug", message: slugError });
	}
	const updateAvailable = mode === "edit" && group.state === "UPDATE_WAITING";
	const resetLabel = updateAvailable ? "Apply Hephaestus update" : "Restore Hephaestus default";
	const resetPendingLabel = updateAvailable ? "Applying update…" : "Restoring default…";
	const submitLabel = SUBMIT_LABELS[mode][pending === "save" ? "pending" : "idle"];

	const submit = (event: React.SubmitEvent<HTMLFormElement>) => {
		event.preventDefault();
		const [first] = errorSummary;
		if (first) {
			// The summary mounts above the field, so it is in the page before the field scrolls into view.
			flushSync(() => setRefusals((count) => count + 1));
			focusFormError(first);
			return;
		}
		onSubmit({
			slug: form.slug,
			name: form.name.trim(),
			description: form.description.trim() || null,
			icon: form.icon,
			color: form.color,
		});
	};

	return (
		<>
			<AlertDialog open={resetOpen} onOpenChange={setResetOpen}>
				<ConfirmDialogContent
					title={`${resetLabel}?`}
					description="This replaces the customization and discards unsaved changes. It does not change whether workspace admins can add the group. Existing workspace copies remain unchanged. Future updates apply automatically until the group is customized again."
					confirmVariant="default"
					confirmLabel={pending === "restore" ? resetPendingLabel : resetLabel}
					pending={pending === "restore"}
					onConfirm={() => onUseHephaestusVersion?.()}
				/>
			</AlertDialog>

			{unsavedChanges.dialog}

			<form onSubmit={submit} className="flex min-h-0 flex-1 flex-col" noValidate>
				<DrawerBody className="flex flex-col gap-8">
					{refreshAlert}
					<FormErrorSummary key={refusals} errors={refusals > 0 ? errorSummary : []} />

					{mode === "edit" && (
						<HephaestusVersionPanel
							status={group}
							kind="group"
							shipped={group.shipped === null ? undefined : groupVersionFields(group.shipped)}
							pending={pending}
							disabled={conflict ?? false}
							onUseHephaestusVersion={
								canUseHephaestusVersion(group) && onUseHephaestusVersion
									? () => setResetOpen(true)
									: undefined
							}
							onKeepCurrentDefinition={onKeepCurrentDefinition}
						/>
					)}

					<AlertRegion>
						{conflict === true && (
							<div className="space-y-2">
								<Alert variant="warning">
									<RotateCcw />
									<AlertTitle>This group changed while you were editing</AlertTitle>
									<AlertDescription>
										Your draft is safe. Continue with it and save to replace the latest changes, or
										leave this page and reopen the group to see them.
									</AlertDescription>
								</Alert>
								{onContinueWithDraft && (
									<Button type="button" variant="outline" size="sm" onClick={onContinueWithDraft}>
										Continue with your draft
									</Button>
								)}
							</div>
						)}
					</AlertRegion>

					<fieldset disabled={formDisabled} className="contents">
						{/* See `PracticeDefinitionForm`: the panel is the measure, prose keeps its own. */}
						<div className="space-y-8">
							<p className="max-w-2xl text-sm text-muted-foreground">
								Fields marked <span aria-hidden>*</span>
								<span className="sr-only">with an asterisk</span> are required.
							</p>

							<section className="space-y-4">
								<h2 className="text-lg font-semibold">General</h2>
								<FieldGroup className="gap-4">
									<Field>
										<FieldLabel>Name *</FieldLabel>
										<Input
											id="group-name"
											ref={(control) => control?.setCustomValidity(nameError)}
											value={form.name}
											onChange={(event) => handleNameChange(event.target.value)}
											placeholder="e.g. Code review"
											required
											minLength={3}
											maxLength={128}
										/>
										<FieldError>{nameError}</FieldError>
									</Field>

									<Field>
										<FieldLabel>Identifier {mode === "create" && "*"}</FieldLabel>
										<div className="flex items-center gap-2">
											<Input
												id="group-slug"
												ref={(control) => control?.setCustomValidity(slugError)}
												value={form.slug}
												onChange={(event) =>
													setForm((previous) => ({ ...previous, slug: event.target.value }))
												}
												disabled={mode === "edit"}
												required={mode === "create"}
												minLength={3}
												maxLength={64}
											/>
											{slugWasEdited && (
												<Button
													type="button"
													variant="ghost"
													size="icon-sm"
													onClick={() =>
														setForm((previous) => ({
															...previous,
															slug: generateSlug(previous.name),
														}))
													}
													aria-label="Reset to generated identifier"
												>
													<RotateCcw className="size-3.5" aria-hidden />
												</Button>
											)}
										</div>
										<FieldDescription>
											Used in URLs and integrations. It cannot be changed later.
										</FieldDescription>
										<FieldError>{slugError}</FieldError>
									</Field>

									<Field>
										<FieldLabel>Description</FieldLabel>
										<Textarea
											value={form.description}
											rows={3}
											onChange={(event) =>
												setForm((previous) => ({ ...previous, description: event.target.value }))
											}
											placeholder="e.g. Reviewing a change so problems surface early"
											maxLength={500}
										/>
										<FieldDescription>
											What this group develops, in the words a developer would use.
										</FieldDescription>
									</Field>
								</FieldGroup>
							</section>

							<section className="space-y-4">
								<h2 className="text-lg font-semibold">Presentation</h2>
								<FieldGroup className="gap-4">
									<div className="flex flex-col gap-2">
										<Label htmlFor="group-appearance">Appearance</Label>
										<GroupVisualPicker
											id="group-appearance"
											describedBy="group-appearance-help"
											name={form.name}
											icon={form.icon}
											color={form.color}
											onChange={(patch) =>
												setForm((previous) => ({
													...previous,
													...(patch.icon === undefined ? {} : { icon: patch.icon }),
													...(patch.color === undefined ? {} : { color: patch.color }),
												}))
											}
											disabled={formDisabled}
										/>
										<FieldDescription id="group-appearance-help">
											New workspace copies use this icon and color.
										</FieldDescription>
									</div>
								</FieldGroup>
							</section>
						</div>
					</fieldset>
				</DrawerBody>

				<DrawerFooter>
					{cancel}
					<Button pending={pending === "save"} type="submit" disabled={formDisabled || conflict}>
						{submitLabel}
					</Button>
				</DrawerFooter>
			</form>
		</>
	);
}
