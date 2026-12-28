import { Link } from "@tanstack/react-router";

import { useId, useRef, useState } from "react";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { hasText } from "@/lib/text";

import type { WorkspaceOnboardingLink, WorkspaceOnboardingSettings } from "@/api/types.gen";
import { SettingField, SettingRow, SettingGroup } from "@/components/patterns/forms/SettingGroup";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";

import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import {
	Alert,
	AlertAction,
	AlertDescription,
	AlertRegion,
	AlertTitle,
} from "@/components/ui/alert";
import { Button, buttonVariants } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";

import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";
import { useUnsavedChanges } from "@/hooks/use-unsaved-changes";

export type SettingsSubmission =
	| { status: "idle" }
	| { status: "saving" }
	| { status: "error"; message: string };

export interface WorkspaceOnboardingSettingsPageProps {
	workspaceSlug: string;
	embedded?: boolean;
	state:
		| { status: "read-only"; settings: WorkspaceOnboardingSettings }
		| { status: "loading" }
		| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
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
	embedded = false,
}: WorkspaceOnboardingSettingsPageProps) {
	const content = (
		<>
			{state.status === "read-only" && (
				<p>
					Member onboarding is {state.settings.enabled ? "on" : "off"}. The workspace owner can
					change it.
				</p>
			)}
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
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && (
				<SettingsForm key={workspaceSlug} workspaceSlug={workspaceSlug} {...state} />
			)}
		</>
	);
	if (embedded && state.status === "ready") {
		return content;
	}
	if (embedded) {
		return <SettingGroup title="First visit">{content}</SettingGroup>;
	}
	return (
		<PageLayout width="reading">
			<PageHeader title={PAGE_LABELS["member-onboarding"]} />
			{content}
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
	const focusSwitch = useFocusOnLeave(enabledRef);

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

	return (
		<>
			{/* Beside the form, not in it: the dialog's own buttons would nest a form inside this one. */}
			{guard.dialog}
			<form
				className="space-y-3"
				onSubmit={(event) => {
					event.preventDefault();
					void save();
				}}
			>
				<SettingGroup
					title="First visit"
					actions={
						<Link
							to="/w/$workspaceSlug/models"
							params={{ workspaceSlug }}
							className={buttonVariants({ variant: "outline" })}
						>
							Configure AI models
						</Link>
					}
				>
					<SettingField
						label="Ask members to set up on their first visit"
						description="Members can finish later in Your settings. Their AI choice applies to all workspaces. Reviews do not wait for an answer."
					>
						<Switch
							ref={enabledRef}
							id={`${id}-enabled`}
							checked={draft.enabled}
							onCheckedChange={(enabled) => edit({ enabled })}
							disabled={saving}
						/>
					</SettingField>
					{links.length === 0 ? (
						<SettingRow
							label="No integrations to require"
							description="An instance admin must enable account linking. Connect Slack or Outline before you require an account."
						>
							<Link
								to="/w/$workspaceSlug/integrations"
								params={{ workspaceSlug }}
								className={buttonVariants({ variant: "outline" })}
							>
								Open integrations
							</Link>
						</SettingRow>
					) : (
						<SettingGroup
							level={3}
							title="Required account links"
							description="Members connect these accounts to finish setup. Unavailable links do not block setup."
						>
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
									<SettingField
										key={link.connectionId}
										label={link.displayName}
										description={hasText(detail) ? detail : undefined}
										disabled={unavailable}
									>
										<Checkbox
											id={controlId}
											checked={required}
											disabled={saving || unavailable}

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
									</SettingField>
								);
							})}
						</SettingGroup>
					)}
				</SettingGroup>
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
								<Button
									type="button"
									variant="outline"
									size="sm"
									ref={focusSwitch}
									onClick={() => setEdits(undefined)}
								>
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
				<div className="flex flex-wrap justify-end gap-3">
					<Button
						pending={saving}
						type="submit"
						disabled={saving || !changed || conflicted}
						aria-describedby={conflicted ? `${id}-conflict` : undefined}
						data-agent-confirm="Saves the onboarding settings of this workspace."
					>
						{saving ? "Saving…" : "Save first visit"}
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
