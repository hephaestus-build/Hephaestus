import preview from "#.storybook/preview";
import { ci } from "@/integrations/gitlab/items/pull-request/pipeline-state";
import { Badge } from "./Badge";
import { issue, mergeRequest, review } from "./states";

/** Compare work and review states and CI jobs. */
const meta = preview.meta({
	component: Badge,
	parameters: { layout: "padded" },
	args: { value: mergeRequest.DRAFT, register: "native", textOnly: true },
	argTypes: { value: { control: false } },
});
export const Default = meta.story();
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
});
export const Open = meta.story({ args: { value: mergeRequest.OPEN, textOnly: false } });
export const Merged = meta.story({ args: { value: mergeRequest.MERGED, textOnly: false } });
export const Closed = meta.story({ args: { value: mergeRequest.CLOSED, textOnly: false } });
export const OpenIssue = meta.story({ args: { value: issue.OPEN } });
export const ClosedIssue = meta.story({ args: { value: issue.CLOSED } });
export const ReviewChangesRequested = meta.story({
	args: { value: review.CHANGES_REQUESTED, textOnly: false },
});
export const ReviewPhone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	args: { value: review.CHANGES_REQUESTED, textOnly: false },
});
export const ReviewWaiting = meta.story({ args: { value: review.REQUESTED, textOnly: false } });
export const ReviewStarted = meta.story({
	args: { value: review.REVIEW_STARTED, textOnly: false },
});
export const ReviewCommented = meta.story({ args: { value: review.COMMENTED, textOnly: false } });
export const ReviewApproved = meta.story({ args: { value: review.APPROVED, textOnly: false } });
export const ReviewFailed = meta.story({ args: { value: review.REVIEW_FAILED, textOnly: false } });
export const JobRunning = meta.story({ args: { value: ci.running, textOnly: false } });
export const JobPhone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	args: { value: ci.running, textOnly: false },
});
export const JobCreated = meta.story({ args: { value: ci.created, textOnly: false } });
export const JobWaitingForResource = meta.story({
	args: { value: ci.waiting_for_resource, textOnly: false },
});
export const JobPending = meta.story({ args: { value: ci.pending, textOnly: false } });
export const JobPreparing = meta.story({ args: { value: ci.preparing, textOnly: false } });
export const JobFailed = meta.story({ args: { value: ci.failed, textOnly: false } });
export const JobPassed = meta.story({ args: { value: ci.success, textOnly: false } });
export const JobCanceling = meta.story({ args: { value: ci.canceling, textOnly: false } });
export const JobCanceled = meta.story({ args: { value: ci.canceled, textOnly: false } });
export const JobSkipped = meta.story({ args: { value: ci.skipped, textOnly: false } });
export const JobManual = meta.story({ args: { value: ci.manual, textOnly: false } });
export const JobScheduled = meta.story({ args: { value: ci.scheduled, textOnly: false } });
export const JobAllowedFailure = meta.story({ args: { value: ci.warning, textOnly: false } });
export const JobWaitingForCallback = meta.story({
	args: { value: ci.waiting_for_callback, textOnly: false },
});
