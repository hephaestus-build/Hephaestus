import {
	GitLabCheckCircleIcon,
	GitLabClockIcon,
} from "@/integrations/gitlab/foundations/gitlab-icons";
import * as icon from "@/integrations/gitlab/foundations/glyphs";
import { state } from "./states";
import tone from "./State.module.css";

// Apart from `states.ts`: the bundler keeps each of these calls in every load that imports that module.
export const health = {
	onTrack: state("On track", icon.StatusSuccess, tone.success),
	attention: state("Needs attention", icon.StatusAlert, tone.warning),
	atRisk: state("At risk", icon.StatusFailed, tone.danger),
};
export const workflow = {
	triage: state("Triage", icon.DottedCircle),
	todo: state("To do", icon.StatusWaiting),
	active: state("In progress", icon.StatusRunning, tone.info),
	done: state("Done", icon.StatusSuccess, tone.success),
	canceled: state("Won’t do", icon.StatusCancelled, tone.danger),
	duplicate: state("Duplicate", icon.StatusCancelled, tone.danger),
};
export const todo = {
	pending: state("To Do", icon.TodoAdd, tone.info),
	snoozed: state("Snoozed", GitLabClockIcon, tone.brand),
	done: state("Done", icon.TodoDone, tone.success),
};
export const mergeChecks = {
	checking: state("Checking if merge request can be merged", icon.StatusRunning, tone.info),
	conflict: state("Merge conflicts", icon.EntityBlocked, tone.danger),
	rebase: state("Rebase required", icon.Retry, tone.warning),
	blocked: state("Merge blocked", icon.StatusFailed, tone.danger),
	bypassed: state("Merge with caution", icon.StatusAlert, tone.warning),
	ready: state("Ready to merge!", GitLabCheckCircleIcon, tone.success),
	auto: state("Auto-merge enabled", icon.RocketLaunch, tone.info),
	train: state("On the merge train", icon.Pipeline, tone.info),
};
