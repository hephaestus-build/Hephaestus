import { Link } from "@tanstack/react-router";
import { HandshakeIcon, InfoIcon, Link2Icon } from "lucide-react";
import { useId, useRef, useState } from "react";
import { hasText } from "@/lib/text";

import type { WorkspaceOnboardingLink, WorkspaceOnboardingSettings } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { PageHeader } from "@/components/layout/PageHeader";
import { PageLayout } from "@/components/layout/PageLayout";
import { Section } from "@/components/layout/Section";
import {
	Alert,
	AlertAction,
	AlertDescription,
	AlertRegion,
	AlertTitle,
} from "@/components/ui/alert";
import { Button, buttonVariants } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
import {
	Empty,
	EmptyContent,
	EmptyDescription,
	EmptyHeader,
	EmptyMedia,
	EmptyTitle,
} from "@/components/ui/empty";
import {
	Field,
	FieldContent,
	FieldDescription,
	FieldGroup,
	FieldLabel,
	FieldTitle,
} from "@/components/ui/field";
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";
import { useUnsavedChanges } from "@/hooks/use-unsaved-changes";

export type SettingsSubmission =
	| { status: "idle" }
	| { status: "saving" }
	| { status: "error"; message: string };

export interface WorkspaceOnboardingSettingsPageProps {
	workspaceSlug: string;
	state:
		| { status: "loading" }
		| { status: "error"; error: unknown; onRetry: () => void }
		| {
				status: "ready";
				settings: WorkspaceOnboardingSettings;
				links: WorkspaceOnboardingLink[];
				submission: SettingsSubmission;
				/**
				 * Resolves once the server holds the draft, which is when it folds into `settings`; a
				 * rejection keeps the draft for a retry and is reported through `submission`.
				 */
				onSave: (settings: WorkspaceOnboardingSettings) => Promise<unknown>;
		  };
}

type SettingsFormProps = Pick<WorkspaceOnboardingSettingsPageProps, "workspaceSlug"> &
	Omit<Extract<WorkspaceOnboardingSettingsPageProps["state"], { status: "ready" }>, "status">;

export function WorkspaceOnboardingSettingsPage({
	workspaceSlug,
	state,
}: WorkspaceOnboardingSettingsPageProps) {
	return (
		<PageLayout className="max-w-3xl">
			<PageHeader
				icon={<HandshakeIcon />}
				title="Member onboarding"
				description="Choose how members set up after they join this workspace. This page does not grant membership."
			/>
			{state.status === "loading" && (
				<div
					role="region"
					aria-label="Loading onboarding settings"
					aria-busy="true"
					className="space-y-6"
				>
					<Skeleton className="h-20 w-full" />
					<Skeleton className="h-48 w-full" />
					<Skeleton className="h-32 w-full" />
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load onboarding settings"
					error={state.error}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && (
				<SettingsForm key={workspaceSlug} workspaceSlug={workspaceSlug} {...state} />
			)}
		</PageLayout>
	);
}

interface Edits {
	/** The revision the reader started from; the save carries it so the server can refuse a stale one. */
	baseRevision: number;
	patch: Partial<WorkspaceOnboardingSettings>;
	/**
	 * Set when a save of this draft was refused. `submission` outlives the draft — the route keeps
	 * the last mutation's error until the next one — so the alert is shown for the draft it is about
	 * and not for one started after Discard.
	 */
	refused?: true;
}

/** The server treats the ids as a set; unchecking and re-checking one must not read as a change. */
function sameIds(a: readonly number[], b: readonly number[]) {
	return a.length === b.length && a.every((id) => b.includes(id));
}

function sameSettings(a: WorkspaceOnboardingSettings, b: WorkspaceOnboardingSettings) {
	return a.enabled === b.enabled && sameIds(a.requiredConnectionIds, b.requiredConnectionIds);
}

/**
 * Keyed on the workspace only, so a save or another owner's change reaches the form as new
 * `settings` while it stays mounted. Nothing is copied into state: a pristine form renders
 * `settings` as they arrive, and an edited one renders `settings` under its patch.
 */
function SettingsForm({ workspaceSlug, settings, links, submission, onSave }: SettingsFormProps) {
	const id = useId();
	const [edits, setEdits] = useState<Edits>();
	const draft = { ...settings, ...edits?.patch };
	const changed = edits !== undefined && !sameSettings(draft, settings);
	// A revision that moved under a draft that now equals it has nothing to lose, so it is not
	// announced: the post-save frame, before the draft folds, would otherwise read as a conflict.
	const conflicted = edits !== undefined && changed && edits.baseRevision !== settings.revision;
	const saving = submission.status === "saving";
	// Not `track`ed: the hook's latch stays down after a resolved save, which is right for a form that
	// navigates away and wrong for one that stays. Here success folds the draft, so the guard drops
	// because there is nothing dirty left.
	const guard = useUnsavedChanges({ isDirty: changed, disabled: saving });
	const enabledRef = useRef<HTMLButtonElement>(null);

	const edit = (patch: Partial<WorkspaceOnboardingSettings>) =>
		setEdits((current) => ({
			...current,
			baseRevision: current?.baseRevision ?? settings.revision,
			patch: { ...current?.patch, ...patch },
		}));
	const save = async () => {
		if (!edits || !changed || conflicted) {
			return;
		}
		try {
			await onSave({ ...draft, revision: edits.baseRevision });
			setEdits(undefined);
		} catch {
			setEdits((current) => current && { ...current, refused: true });
		}
	};
	// The button that loads them unmounts with its alert, so focus is handed to the first control
	// rather than dropped on the body.
	const loadCurrent = () => {
		setEdits(undefined);
		enabledRef.current?.focus();
	};

	return (
		<>
			{/* Beside the form, not in it: the dialog's own buttons would nest a form inside this one. */}
			{guard.dialog}
			<form
				className="space-y-8"
				onSubmit={(event) => {
					event.preventDefault();
					void save();
				}}
			>
				<Section
					title="First visit"
					actions={
						<Link
							to="/w/$workspaceSlug/admin/models"
							params={{ workspaceSlug }}
							className={buttonVariants({ variant: "outline" })}
						>
							Configure AI models
						</Link>
					}
				>
					<FieldGroup>
						<Field orientation="horizontal">
							<Switch
								ref={enabledRef}
								id={`${id}-enabled`}
								checked={draft.enabled}
								onCheckedChange={(enabled) => edit({ enabled })}
								disabled={saving}
								aria-describedby={`${id}-enabled-description`}
							/>
							<FieldContent>
								<FieldLabel htmlFor={`${id}-enabled`}>
									Ask members to set up on their first visit
								</FieldLabel>
								<FieldDescription id={`${id}-enabled-description`}>
									Members see the setup page once. They can finish it later from Your AI choice in
									the sidebar. Each member answers once for all their workspaces, so members who
									answered elsewhere are only asked to connect required accounts. Once this is on,
									every member must choose before AI runs for them. Turning it off does not undo
									that.
								</FieldDescription>
							</FieldContent>
						</Field>
					</FieldGroup>
					<AlertRegion>
						{draft.aiChoiceRequired && !draft.enabled && (
							<Alert>
								<InfoIcon aria-hidden="true" />
								<AlertTitle>Members still have to choose</AlertTitle>
								<AlertDescription>
									Members who have not chosen get no practice reviews and no conversation answers.
									Turn the setup page on so they can choose.
								</AlertDescription>
							</Alert>
						)}
					</AlertRegion>
				</Section>
				<Section
					title="Required account links"
					description={
						links.length > 0
							? "Members connect these to finish setup. An unavailable link never holds a member up. Clear a requirement to make the link optional."
							: undefined
					}
				>
					{links.length === 0 ? (
						<Empty variant="outlined">
							<EmptyHeader>
								<EmptyMedia variant="icon">
									<Link2Icon />
								</EmptyMedia>
								<EmptyTitle>No integrations to require</EmptyTitle>
								<EmptyDescription>
									Connect Slack or Outline under Integrations. If an integration is active but still
									unavailable here, ask your instance admin to allow connecting accounts for it.
								</EmptyDescription>
							</EmptyHeader>
							<EmptyContent>
								<Link
									to="/w/$workspaceSlug/admin/integrations"
									params={{ workspaceSlug }}
									className={buttonVariants({ variant: "outline" })}
								>
									Open integrations
								</Link>
							</EmptyContent>
						</Empty>
					) : (
						<div className="grid gap-3">
							{links.map((link) => {
								const required = draft.requiredConnectionIds.includes(link.connectionId);
								// Clearing a broken link's requirement must stay possible, so only an unavailable
								// link that is not yet required is out of reach.
								const unavailable = !link.available && !required;
								let detail = link.teamName;
								if (!link.available) {
									detail = required
										? "Unavailable. Repair it under Integrations or clear this requirement."
										: "Unavailable. Repair it under Integrations before requiring it.";
								}
								const controlId = `${id}-link-${link.connectionId}`;
								return (
									<FieldLabel key={link.connectionId} htmlFor={controlId}>
										<Field orientation="horizontal" data-disabled={unavailable || undefined}>
											<Checkbox
												id={controlId}
												checked={required}
												disabled={saving || unavailable}
												aria-labelledby={`${controlId}-title`}
												aria-describedby={hasText(detail) ? `${controlId}-detail` : undefined}
												onCheckedChange={(checked) =>
													edit({
														requiredConnectionIds: checked
															? [...draft.requiredConnectionIds, link.connectionId]
															: draft.requiredConnectionIds.filter(
																	(value) => value !== link.connectionId,
																),
													})
												}
											/>
											<FieldContent>
												<FieldTitle id={`${controlId}-title`}>{link.displayName}</FieldTitle>
												{hasText(detail) && (
													<FieldDescription id={`${controlId}-detail`}>{detail}</FieldDescription>
												)}
											</FieldContent>
										</Field>
									</FieldLabel>
								);
							})}
						</div>
					)}
				</Section>
				<AlertRegion>
					{conflicted && (
						<Alert variant="warning">
							<AlertTitle id={`${id}-conflict`}>
								Someone changed these settings while you were editing
							</AlertTitle>
							<AlertDescription>
								Load the current settings to keep editing. Your draft will be replaced.
							</AlertDescription>
							<AlertAction>
								<Button type="button" variant="outline" size="sm" onClick={loadCurrent}>
									Load current settings
								</Button>
							</AlertAction>
						</Alert>
					)}
				</AlertRegion>
				{submission.status === "error" && edits?.refused && (
					<Alert variant="destructive">
						<AlertTitle>We could not save onboarding settings</AlertTitle>
						<AlertDescription>{submission.message}</AlertDescription>
					</Alert>
				)}
				<div className="flex flex-wrap gap-3">
					<Button
						pending={saving}
						type="submit"
						disabled={saving || !changed || conflicted}
						aria-describedby={conflicted ? `${id}-conflict` : undefined}
					>
						{saving ? "Saving…" : "Save onboarding settings"}
					</Button>
					<Button
						type="button"
						variant="outline"
						disabled={saving || !changed}
						onClick={() => setEdits(undefined)}
					>
						Discard changes
					</Button>
				</div>
			</form>
		</>
	);
}
