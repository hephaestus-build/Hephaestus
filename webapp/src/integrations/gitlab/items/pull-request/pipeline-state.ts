import type { CheckState } from "@/api/types.gen";
import type { NativeState } from "@/domain/integrations/contract/define-integration";
import { state } from "@/integrations/gitlab/components/states";
import { GitLabStatusFailedIcon } from "@/integrations/gitlab/foundations/gitlab-icons";
import * as icon from "@/integrations/gitlab/foundations/glyphs";
import tone from "@/integrations/gitlab/components/State.module.css";

export const ci = {
	created: state("Created", icon.StatusCreatedOutline),
	waiting_for_resource: state("Waiting for resource", icon.StatusWaiting),
	waiting_for_callback: state("Waiting for callback", icon.StatusPendingOutline, tone.warning),
	preparing: state("Preparing", icon.StatusPreparingOutline),
	pending: state("Pending", icon.StatusPendingOutline, tone.warning),
	running: state("Running", icon.StatusRunningOutline, tone.info),
	success: state("Passed", icon.StatusSuccessOutline, tone.success),
	failed: state("Failed", GitLabStatusFailedIcon, tone.danger),
	canceling: state("Canceling", icon.StatusCanceledOutline),
	canceled: state("Canceled", icon.StatusCanceledOutline),
	skipped: state("Skipped", icon.StatusSkippedOutline),
	manual: state("Manual", icon.StatusManualOutline),
	scheduled: state("Scheduled", icon.StatusScheduledOutline),
	warning: state("Failed (allowed to fail)", icon.StatusWarningOutline, tone.warning),
	warnings: state("Passed with warnings", icon.StatusWarningOutline, tone.warning),
	blocked: state("Blocked", icon.StatusManualOutline),
};

// GitLabHeadPipeline groups all unfinished runs, and combines canceling with canceled.
export const headChecks = {
	SUCCESS: ci.success,
	FAILURE: ci.failed,
	PENDING: ci.pending,
	CANCELLED: ci.canceled,
	SKIPPED: ci.skipped,
	NO_PIPELINE: state("No pipeline", icon.DashCircle),
} satisfies Partial<Record<CheckState, NativeState>>;

export interface Job {
	name: string;
	result: Exclude<keyof typeof ci, "blocked" | "warnings">;
	duration?: string;
}
export interface Stage {
	name: string;
	result: Exclude<keyof typeof ci, "warning">;
	jobs: readonly Job[];
}
export interface Pipeline {
	id: number;
	result: Stage["result"];
	ref: string;
	sha: string;
	source: "Merge request" | "Branch" | "Tag" | "Merge train" | "Scheduled" | "Child pipeline";
	stages: readonly Stage[];
	duration?: string;
	coverage?: { percent: number; change: number };
}
