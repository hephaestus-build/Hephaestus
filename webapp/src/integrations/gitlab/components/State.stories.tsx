import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";

/** Compare work and review states, CI jobs, workflow stages and issue health. */
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => <GuideSample id="GL-40" /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-40" />,
});
export const Open = meta.story({ render: () => <GuideSample id="GL-41" /> });
export const Merged = meta.story({ render: () => <GuideSample id="GL-42" /> });
export const Closed = meta.story({ render: () => <GuideSample id="GL-43" /> });
export const OpenIssue = meta.story({ render: () => <GuideSample id="GL-78" /> });
export const ClosedIssue = meta.story({ render: () => <GuideSample id="GL-79" /> });

export const WorkflowInProgress = meta.story({ render: () => <GuideSample id="GL-84" /> });
export const WorkflowPhone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-84" />,
});
export const WorkflowTriage = meta.story({ render: () => <GuideSample id="GL-82" /> });
export const WorkflowToDo = meta.story({ render: () => <GuideSample id="GL-83" /> });
export const WorkflowDone = meta.story({ render: () => <GuideSample id="GL-85" /> });
export const WorkflowWontDo = meta.story({ render: () => <GuideSample id="GL-86" /> });
export const WorkflowDuplicate = meta.story({ render: () => <GuideSample id="GL-96" /> });

export const HealthNeedsAttention = meta.story({ render: () => <GuideSample id="GL-88" /> });
export const HealthPhone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-88" />,
});
export const HealthOnTrack = meta.story({ render: () => <GuideSample id="GL-87" /> });
export const HealthAtRisk = meta.story({ render: () => <GuideSample id="GL-89" /> });

export const ReviewChangesRequested = meta.story({ render: () => <GuideSample id="GL-53" /> });
export const ReviewPhone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-53" />,
});
export const ReviewWaiting = meta.story({ render: () => <GuideSample id="GL-51" /> });
export const ReviewStarted = meta.story({ render: () => <GuideSample id="GL-97" /> });
export const ReviewCommented = meta.story({ render: () => <GuideSample id="GL-52" /> });
export const ReviewApproved = meta.story({ render: () => <GuideSample id="GL-54" /> });
export const ReviewFailed = meta.story({ render: () => <GuideSample id="GL-98" /> });

export const JobRunning = meta.story({ render: () => <GuideSample id="GL-64" /> });
export const JobPhone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-64" />,
});
export const JobCreated = meta.story({ render: () => <GuideSample id="GL-60" /> });
export const JobWaitingForResource = meta.story({ render: () => <GuideSample id="GL-61" /> });
export const JobPending = meta.story({ render: () => <GuideSample id="GL-62" /> });
export const JobPreparing = meta.story({ render: () => <GuideSample id="GL-63" /> });
export const JobFailed = meta.story({ render: () => <GuideSample id="GL-65" /> });
export const JobPassed = meta.story({ render: () => <GuideSample id="GL-66" /> });
export const JobCanceling = meta.story({ render: () => <GuideSample id="GL-67" /> });
export const JobCanceled = meta.story({ render: () => <GuideSample id="GL-68" /> });
export const JobSkipped = meta.story({ render: () => <GuideSample id="GL-69" /> });
export const JobManual = meta.story({ render: () => <GuideSample id="GL-70" /> });
export const JobScheduled = meta.story({ render: () => <GuideSample id="GL-71" /> });
export const JobAllowedFailure = meta.story({ render: () => <GuideSample id="GL-72" /> });
export const JobWaitingForCallback = meta.story({ render: () => <GuideSample id="GL-73" /> });
