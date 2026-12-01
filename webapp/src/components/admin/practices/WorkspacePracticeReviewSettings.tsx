import { Link } from "@tanstack/react-router";
import { cn } from "cn";
import { AlertCircle } from "lucide-react";
import { useState } from "react";
import { z } from "zod";
import type {
	ModelAssignment,
	PracticeReviewSettings as PracticeReviewSettingsData,
	UpdatePracticeReviewSettingsRequest,
	UpdateWorkspaceFeaturesRequest,
} from "@/api/types.gen";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button, buttonVariants } from "@/components/ui/button";
import {
	Field,
	FieldContent,
	FieldDescription,
	FieldError,
	FieldLabel,
} from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Switch } from "@/components/ui/switch";
import { reviewModelRunnable } from "./review/review-readiness";
import { WorkspaceGeneratedPathsSettings } from "./WorkspaceGeneratedPathsSettings";
import { WorkspaceInheritedSettingHint } from "./WorkspaceInheritedSettingHint";
import {
	WorkspacePracticeReviewScopeSettings,
	type WorkspacePracticeReviewScopeSettingsProps,
} from "./WorkspacePracticeReviewScopeSettings";

export type PracticeReviewField = NonNullable<UpdatePracticeReviewSettingsRequest["reset"]>[number];
export type PracticeReviewWorkspaceUpdate = Pick<
	UpdateWorkspaceFeaturesRequest,
	"practicesEnabled" | "practiceReviewEventEnabled" | "practiceReviewRequestEnabled"
>;

export interface WorkspacePracticeReviewSettingsProps {
	workspaceSlug: string;
	model:
		| { status: "loading" }
		| { status: "error"; onRetry: () => void }
		| { status: "ready"; binding?: ModelAssignment };
	workspace: {
		enabled: boolean;
		startsFromActivity: boolean;
		startsOnRequest: boolean;
		isSaving: boolean;
		onUpdate: (settings: PracticeReviewWorkspaceUpdate) => void;
	};
	policy: {
		settings: PracticeReviewSettingsData;
		isSaving: boolean;
		onUpdate: (settings: UpdatePracticeReviewSettingsRequest, sourceEtag?: string) => Promise<void>;
		onReset: (field: PracticeReviewField) => void;
	};
	scope: Pick<WorkspacePracticeReviewScopeSettingsProps, "preview" | "repositories" | "people">;
}

export function WorkspacePracticeReviewSettings({
	workspaceSlug,
	model,
	workspace,
	policy,
	scope,
}: WorkspacePracticeReviewSettingsProps) {
	return (
		<div className="space-y-8">
			<ReviewStatusSection workspaceSlug={workspaceSlug} model={model} workspace={workspace} />
			<ReviewTimingSection workspace={workspace} policy={policy} />
			<WorkspacePracticeReviewScopeSettings
				settings={policy.settings}
				preview={scope.preview}
				onSave={async (reviewScope, sourceEtag) => policy.onUpdate({ reviewScope }, sourceEtag)}
				repositories={scope.repositories}
				people={scope.people}
			/>
			<WorkspaceGeneratedPathsSettings
				settings={policy.settings}
				repositories={scope.repositories}
				isSaving={policy.isSaving}
				onSave={policy.onUpdate}
			/>
		</div>
	);
}

function ReviewStatusSection({
	workspaceSlug,
	model,
	workspace,
}: Pick<WorkspacePracticeReviewSettingsProps, "workspaceSlug" | "model" | "workspace">) {
	const modelRunnable = reviewModelRunnable(model);
	const modelUnavailable = model.status !== "ready" || !modelRunnable;

	return (
		<section className="space-y-4" aria-labelledby="review-status-heading">
			<div className="space-y-1">
				<h2 id="review-status-heading" className="text-lg font-semibold">
					Automated review
				</h2>
				<p className="text-sm text-muted-foreground">
					Hephaestus reviews new work against every practice it reviews automatically. Practices
					reviewed by people or by nobody are left out. Feedback mode decides separately where
					observations become feedback.
				</p>
			</div>
			<Field orientation="horizontal">
				<FieldContent>
					<FieldLabel htmlFor="practice-reviews-enabled">Start practice reviews</FieldLabel>
					<FieldDescription>
						{!workspace.enabled && modelUnavailable
							? "This can be turned on once a review model is ready to run."
							: "New work is reviewed while this is on. Turning it off stops new reviews. Any already running may finish."}
					</FieldDescription>
				</FieldContent>
				<Switch
					id="practice-reviews-enabled"
					checked={workspace.enabled}
					disabled={workspace.isSaving || (!workspace.enabled && modelUnavailable)}
					data-agent-confirm="Starts or stops practice reviews of new work in this workspace."
					// The switch shows the saved value, so it refuses the change and asks for it instead.
					onCheckedChange={(checked, details) => {
						details.cancel();
						workspace.onUpdate({ practicesEnabled: checked });
					}}
				/>
			</Field>
			<ModelReadiness workspaceSlug={workspaceSlug} model={model} runnable={modelRunnable} />
		</section>
	);
}

function ModelReadiness({
	workspaceSlug,
	model,
	runnable,
}: Pick<WorkspacePracticeReviewSettingsProps, "workspaceSlug" | "model"> & { runnable: boolean }) {
	if (model.status === "loading") {
		return null;
	}

	if (model.status === "error") {
		return (
			<Alert variant="warning" role="status">
				<AlertCircle />
				<AlertTitle>We could not check the review model</AlertTitle>
				<AlertDescription>
					<Button variant="outline" size="sm" onClick={model.onRetry}>
						Retry
					</Button>
				</AlertDescription>
			</Alert>
		);
	}

	if (runnable) {
		return (
			<Link
				to="/w/$workspaceSlug/admin/models"
				params={{ workspaceSlug }}
				className={cn(buttonVariants({ variant: "link", size: "sm" }), "h-auto self-start p-0")}
			>
				Change the review model
			</Link>
		);
	}

	return (
		<Alert variant="warning" role="status">
			<AlertCircle />
			<AlertTitle>
				{model.binding ? "The review model is unavailable" : "No review model selected"}
			</AlertTitle>
			<AlertDescription>
				<p>
					{model.binding
						? "The selected model is turned off or was removed, so reviews cannot run."
						: "Reviews cannot run until a model is chosen."}
				</p>
				<Link
					to="/w/$workspaceSlug/admin/models"
					params={{ workspaceSlug }}
					className={cn(buttonVariants({ variant: "outline", size: "sm" }), "mt-2")}
				>
					Choose a review model
				</Link>
			</AlertDescription>
		</Alert>
	);
}

function ReviewTimingSection({
	workspace,
	policy,
}: Pick<WorkspacePracticeReviewSettingsProps, "workspace" | "policy">) {
	const noWayIn = workspace.enabled && !workspace.startsFromActivity && !workspace.startsOnRequest;

	return (
		<section className="space-y-4" aria-labelledby="review-timing-heading">
			<div className="space-y-1">
				<h2 id="review-timing-heading" className="text-lg font-semibold">
					How reviews start
				</h2>
				<p className="text-sm text-muted-foreground">
					Reviews start from activity on connected work or from a request.
				</p>
			</div>
			{noWayIn ? (
				<Alert variant="warning" role="status">
					<AlertCircle />
					<AlertTitle>Nothing can start a review</AlertTitle>
					<AlertDescription>
						Practice reviews are on, but both ways to start one are turned off.
					</AlertDescription>
				</Alert>
			) : null}
			<Field orientation="horizontal">
				<FieldContent>
					<FieldLabel htmlFor="start-from-activity">Start from work activity</FieldLabel>
					<FieldDescription>
						A review starts when connected work reaches an event a practice reviews on, such as
						opened, merged, or published.
					</FieldDescription>
				</FieldContent>
				<Switch
					id="start-from-activity"
					checked={workspace.startsFromActivity}
					disabled={workspace.isSaving}
					data-agent-confirm="Starts or stops reviews when connected work reaches an event that a practice reviews on, in this workspace."
					// The switch shows the saved value, so it refuses the change and asks for it instead.
					onCheckedChange={(checked, details) => {
						details.cancel();
						workspace.onUpdate({ practiceReviewEventEnabled: checked });
					}}
				/>
			</Field>
			<Field orientation="horizontal">
				<FieldContent>
					<FieldLabel htmlFor="start-on-request">Start requested reviews</FieldLabel>
					<FieldDescription>
						Covers the <strong>Request review</strong> button, reviews of past work, recurring
						checks, and <code>/hephaestus review</code> in a GitLab merge request comment. Turning
						this off stops all of them.
					</FieldDescription>
				</FieldContent>
				<Switch
					id="start-on-request"
					checked={workspace.startsOnRequest}
					disabled={workspace.isSaving}
					data-agent-confirm="Allows or stops requested reviews, reviews of past work and recurring checks in this workspace."
					// The switch shows the saved value, so it refuses the change and asks for it instead.
					onCheckedChange={(checked, details) => {
						details.cancel();
						workspace.onUpdate({ practiceReviewRequestEnabled: checked });
					}}
				/>
			</Field>
			<CooldownField
				key={policy.settings.cooldownMinutes}
				value={policy.settings.cooldownMinutes}
				overridden={policy.settings.cooldownMinutesOverride != null}
				policy={policy}
			/>
		</section>
	);
}

const cooldownSchema = z.coerce.number().int().min(0).max(1440);

function CooldownField({
	value,
	overridden,
	policy,
}: {
	value: number;
	overridden: boolean;
	policy: WorkspacePracticeReviewSettingsProps["policy"];
}) {
	const [draft, setDraft] = useState(String(value));
	const parsed = cooldownSchema.safeParse(draft.trim() === "" ? undefined : draft);
	const invalid = !parsed.success;

	return (
		<Field data-invalid={invalid || undefined}>
			<FieldLabel htmlFor="policy-cooldown">Time between reviews (minutes)</FieldLabel>
			<Input
				id="policy-cooldown"
				name="practice-review-cooldown"
				type="number"
				autoComplete="off"
				min={0}
				max={1440}
				step={1}
				value={draft}
				aria-invalid={invalid || undefined}
				aria-describedby={invalid ? "policy-cooldown-error" : undefined}
				disabled={policy.isSaving}
				onChange={(event) => setDraft(event.currentTarget.value)}
				onBlur={() => {
					if (parsed.success && parsed.data !== value) {
						void policy.onUpdate({ cooldownMinutes: parsed.data });
					}
				}}
				className="max-w-32"
			/>
			<FieldDescription>
				Minimum time between reviews of the same pull or merge request, from 0 to 1,440 minutes.
			</FieldDescription>
			{invalid && (
				<FieldError id="policy-cooldown-error">Enter a whole number from 0 to 1,440.</FieldError>
			)}
			<WorkspaceInheritedSettingHint
				label="Time between reviews"
				overridden={overridden}
				inheritedValue={`${value} min`}
				disabled={policy.isSaving}
				onReset={() => policy.onReset("COOLDOWN_MINUTES")}
			/>
		</Field>
	);
}
