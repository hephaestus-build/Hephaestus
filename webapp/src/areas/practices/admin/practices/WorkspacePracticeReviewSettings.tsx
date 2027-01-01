import { Link } from "@tanstack/react-router";
import { AlertCircle } from "lucide-react";
import type {
	ModelAssignment,
	ReviewSettings,
	UpdateReviewSettingsRequest,
	UpdateWorkspaceFeaturesRequest,
} from "@/api/types.gen";
import { SettingSwitch } from "@/components/patterns/forms/SettingField";
import { reviewModelRunnable } from "@/components/practice-vocabulary/review-readiness";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { guidanceFor, reviewComments } from "@/integrations/guidance";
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
		/** The organization turned Reviews off. The switch keeps the value of the workspace. */
		offForOrganization?: boolean;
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
		<section className="space-y-4" aria-labelledby="review-status-heading">
			<div className="space-y-1">
				<h2 id="review-status-heading" className="text-lg font-semibold">
					Automated review
				</h2>
				<p className="text-sm text-muted-foreground">
					Hephaestus checks new work against practices set to automated review. Feedback mode
					controls where members receive feedback.
				</p>
			</div>
			<SettingSwitch
				label="Start practice reviews"
				description={
					<>
						{workspace.offForOrganization === true &&
							"An organization admin turned Reviews off, so no review starts in this workspace. This switch keeps its value. "}
						Turn this off to stop new reviews and end reviews in progress. While Post on the work is
						on, feedback also appears as comments on the work. Everyone who can see the work can
						read them.
					</>
				}
				offAbove={workspace.offForOrganization === true ? "Off for the organization" : undefined}
				checked={workspace.enabled}
				pending={workspace.pending}
				onChange={(checked) => workspace.onUpdate({ practicesEnabled: checked })}
				data-agent-confirm="Starts or stops practice reviews of new work in this workspace."
			/>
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

	const modelLink = (
		<Link
			to="/w/$workspaceSlug/admin/models"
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
				<p>Only practices that need no model can run until a review model is ready.</p>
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
			<SettingSwitch
				label="Start from work activity"
				description="A review starts when connected work reaches an event a practice reviews on, such as opened, merged, or published."
				checked={workspace.startsFromActivity}
				pending={workspace.pending}
				onChange={(checked) => workspace.onUpdate({ practiceReviewEventEnabled: checked })}
				data-agent-confirm="Starts or stops reviews when connected work reaches an event that a practice reviews on, in this workspace."
			/>
			<SettingSwitch
				label="Start requested reviews"
				description={
					<>
						Turn this off to stop requests from the <strong>Request review</strong> button, reviews
						of past work and recurring checks. This also stops requests from{" "}
						<code>/hephaestus review</code> in a comment on {reviewComments}.{" "}
						{guidanceFor("reviewRequest")}
					</>
				}
				checked={workspace.startsOnRequest}
				pending={workspace.pending}
				onChange={(checked) => workspace.onUpdate({ practiceReviewRequestEnabled: checked })}
				data-agent-confirm="Allows or stops requested reviews, reviews of past work and recurring checks in this workspace."
			/>
		</section>
	);
}
