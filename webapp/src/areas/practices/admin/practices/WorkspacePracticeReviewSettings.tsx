import { Link } from "@tanstack/react-router";
import { AlertCircle } from "lucide-react";
import type {
	ModelAssignment,
	ReviewSettings,
	UpdateReviewSettingsRequest,
	UpdateWorkspaceFeaturesRequest,
} from "@/api/types.gen";
import { SettingGroup, SettingSwitch } from "@/components/patterns/forms/SettingGroup";
import { reviewModelRunnable } from "@/components/practice-vocabulary/review-readiness";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";

import { formatNumber } from "@/lib/numbers";
import { WorkspaceGeneratedPathsSettings } from "./WorkspaceGeneratedPathsSettings";
import {
	WorkspacePracticeReviewScopeSettings,
	type WorkspacePracticeReviewScopeSettingsProps,
} from "./WorkspacePracticeReviewScopeSettings";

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
		pending: boolean;
		onUpdate: (settings: PracticeReviewWorkspaceUpdate) => void;
	};
	policy: {
		settings: ReviewSettings;
		pending: boolean;
		onUpdate: (settings: UpdateReviewSettingsRequest, sourceEtag?: string) => Promise<void>;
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
			<ReviewTimingSection workspace={workspace} />
			<p className="text-sm text-muted-foreground">
				<InlineLink
					render={<Link to="/w/$workspaceSlug/admin/members" params={{ workspaceSlug }} />}
				>
					{formatNumber(policy.settings.scopeSummary.selectedPeople)} of{" "}
					{formatNumber(policy.settings.scopeSummary.eligiblePeople)} eligible members
				</InlineLink>{" "}
				are in the saved review scope.
			</p>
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
				pending={policy.pending}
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

	return (
		<SettingGroup
			title="Automated review"
			description="Hephaestus checks new work against practices set to automated review. Feedback mode controls where members receive feedback."
		>
			<SettingSwitch
				label="Start practice reviews"
				description={<>Turn this off to stop new reviews and end reviews in progress.</>}
				checked={workspace.enabled}
				disabled={workspace.pending}
				data-agent-confirm="Starts or stops practice reviews of new work in this workspace."
				onChange={(checked) => {
					workspace.onUpdate({ practicesEnabled: checked });
				}}
			/>

			<ModelReadiness workspaceSlug={workspaceSlug} model={model} runnable={modelRunnable} />
		</SettingGroup>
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
				<AlertTitle>Couldn’t check the review model</AlertTitle>
				<AlertDescription>
					<Button variant="outline" size="sm" onClick={model.onRetry}>
						Retry
					</Button>
				</AlertDescription>
			</Alert>
		);
	}

	const modelLink = (
		<Link
			to="/w/$workspaceSlug/models"
			params={{ workspaceSlug }}
			search={{ purpose: "PRACTICE_REVIEW" }}
		/>
	);
	if (runnable) {
		return (
			<InlineLink render={modelLink} size="sm" className="self-start">
				Change the review model
			</InlineLink>
		);
	}
	return (
		<Alert variant="warning" role="status">
			<AlertCircle />
			<AlertTitle>
				{model.binding ? "The review model is unavailable" : "No review model selected"}
			</AlertTitle>
			<AlertDescription>
				<p>Until a review model is available, only practices that don’t require one can run.</p>
				<InlineLink render={modelLink}>Choose a review model</InlineLink>
			</AlertDescription>
		</Alert>
	);
}

function ReviewTimingSection({
	workspace,
}: Pick<WorkspacePracticeReviewSettingsProps, "workspace">) {
	const noWayIn = workspace.enabled && !workspace.startsFromActivity && !workspace.startsOnRequest;

	return (
		<SettingGroup title="How reviews start">
			{noWayIn ? (
				<Alert variant="warning" role="status">
					<AlertCircle />
					<AlertTitle>No review triggers enabled</AlertTitle>
					<AlertDescription>
						Practice reviews are on, but both ways to start one are turned off.
					</AlertDescription>
				</Alert>
			) : null}
			<SettingSwitch
				label="Start from work activity"
				description={
					<>A practice can start a review when someone opens, merges or publishes work.</>
				}
				checked={workspace.startsFromActivity}
				disabled={workspace.pending}
				data-agent-confirm="Starts or stops reviews when connected work reaches an event that a practice reviews on, in this workspace."
				onChange={(checked) => {
					workspace.onUpdate({ practiceReviewEventEnabled: checked });
				}}
			/>

			<SettingSwitch
				label="Start requested reviews"
				description={
					<>
						Covers the <strong>Request review</strong> button, reviews of past work, recurring
						checks, and <code>/hephaestus review</code> in a GitLab merge request comment. Turning
						this off stops all of them.
					</>
				}
				checked={workspace.startsOnRequest}
				disabled={workspace.pending}
				data-agent-confirm="Allows or stops requested reviews, reviews of past work and recurring checks in this workspace."
				onChange={(checked) => {
					workspace.onUpdate({ practiceReviewRequestEnabled: checked });
				}}
			/>
		</SettingGroup>
	);
}
