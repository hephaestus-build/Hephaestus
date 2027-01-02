import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { expectAlertUpdate } from "@/stories/alert-update";
import { withStandardPage } from "@/stories/decorators";
import { exampleReference } from "@/stories/integrations/test-data";
import { pending } from "@/test/async";

import type { WorkspaceOnboardingLink, WorkspaceOnboardingSettings } from "@/api/types.gen";
import { Button } from "@/components/ui/button";
import { setupLinks } from "@/modules/organizations/membership/setup-links";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";
import { expectGenuinelyDisabled, expectUnavailable } from "@/test/controls";

import {
	type SettingsSubmission,
	WorkspaceOnboardingSettingsPage,
	type WorkspaceOnboardingSettingsPageProps,
} from "./WorkspaceOnboardingSettingsPage";

type State = WorkspaceOnboardingSettingsPageProps["state"];
type ReadyState = Extract<State, { status: "ready" }>;

const SWITCH = "Ask members to set up on their first visit";

const settings = {
	enabled: false,
	revision: 0,
	requiredConnectionIds: [],
} satisfies WorkspaceOnboardingSettings;
const configured = {
	...settings,
	enabled: true,
	revision: 1,
	requiredConnectionIds: [1],
} satisfies WorkspaceOnboardingSettings;
const slack = {
	connectionId: 1,
	displayName: "Slack",
	reference: exampleReference({
		provider: "SLACK",
		kind: "tool",
		id: "1",
		sourceKey: "1",
		title: "Slack",
	}),
	teamName: "Engineering",
	required: true,
	available: true,
	linked: false,
} satisfies WorkspaceOnboardingLink;
const outline = {
	connectionId: 2,
	displayName: "Outline",
	reference: exampleReference({
		provider: "OUTLINE",
		kind: "tool",
		id: "2",
		sourceKey: "2",
		title: "Outline",
	}),
	required: false,
	available: true,
	linked: false,
} satisfies WorkspaceOnboardingLink;
const ready = {
	status: "ready",
	settings,
	links: [],
	submission: { status: "idle" },
	onSave: fn(async () => pending()),
} satisfies ReadyState;

function readyState(state: State): ReadyState {
	if (state.status !== "ready") {
		throw new Error("This story is not in the ready state.");
	}
	return state;
}

/**
 * Renders the idle form and moves to `outcome` on save. A static `saving` state would leave Save
 * disabled by the pristine form rather than by the write, so the disabled assertions would pass on a
 * component that never disables anything. `saved` plays the route's part: the payload comes back
 * as the next `settings` while the promise resolves.
 */
function AfterSave({
	outcome,
	...args
}: WorkspaceOnboardingSettingsPageProps & { outcome: SettingsSubmission | { status: "saved" } }) {
	const { state } = args;
	if (state.status !== "ready") {
		return <WorkspaceOnboardingSettingsPage {...args} />;
	}
	return (
		<Stateful<Pick<ReadyState, "settings" | "submission">>
			initial={{ settings: state.settings, submission: { status: "idle" } }}
		>
			{(value, setValue) => (
				<WorkspaceOnboardingSettingsPage
					{...args}
					state={{
						...state,
						...value,
						onSave: async (payload) => {
							void state.onSave(payload);
							if (outcome.status === "saved") {
								setValue({
									settings: { ...payload, revision: payload.revision + 1 },
									submission: { status: "idle" },
								});
								return;
							}
							setValue({ ...value, submission: outcome });
							return outcome.status === "error"
								? Promise.reject(new Error(outcome.message))
								: pending();
						},
					}}
				/>
			)}
		</Stateful>
	);
}

/** Another owner's save, reaching the form as new `settings` under a draft in progress. */
function ChangedElsewhere(args: WorkspaceOnboardingSettingsPageProps) {
	const { state } = args;
	if (state.status !== "ready") {
		return <WorkspaceOnboardingSettingsPage {...args} />;
	}
	return (
		<Stateful initial={state.settings}>
			{(current, setCurrent) => (
				<>
					<WorkspaceOnboardingSettingsPage {...args} state={{ ...state, settings: current }} />
					<Button
						type="button"
						variant="outline"
						className="m-6"
						onClick={() =>
							setCurrent({
								...current,
								revision: current.revision + 1,
								requiredConnectionIds: [2],
							})
						}
					>
						Change settings elsewhere
					</Button>
				</>
			)}
		</Stateful>
	);
}

/**
 * The owner's page: one switch for the setup page and which account links a member must connect.
 * A requirement on an unavailable link stays clearable, so an owner is never locked into a broken
 * integration; only requiring a broken one is out of reach.
 *
 * The switch is a one-way door on purpose, and its description says so: the first time it is on,
 * the server latches the AI choice as required, and turning the page off afterwards hides the only
 * place a member can answer. The info alert is that latch made visible. An owner-authored welcome
 * text was tried and dropped: Hephaestus introduces the page, and words nobody maintains go stale.
 *
 * "Configure AI models" sits beside the switch although it edits nothing here: what a member can
 * accept is decided by the data handling each of this workspace's models declares, and declaring
 * it happens on the models page.
 */
const meta = preview.meta({
	decorators: [withStandardPage],
	component: WorkspaceOnboardingSettingsPage,
	tags: ["page"],
	parameters: { layout: "fullscreen" },
	args: { workspaceSlug: "engineering", state: ready },
	// `state` is a union carrying callbacks; the JSON control docgen infers for it edits nothing.
	argTypes: { state: { control: false } },
});

export const Default = meta.story();

export const Empty = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No integrations to require")).toBeVisible();
		await expect(canvas.getByText(/Connect a tool in Integrations/u)).toBeVisible();
		// "Members connect these…" would point at cards that are not on screen.
		await expect(canvas.queryByText(/Members connect these/u)).toBeNull();
		await expect(canvas.getByRole("link", { name: "Open integrations" })).toHaveAttribute(
			"href",
			"/w/engineering/admin/integrations",
		);
		// Nobody has been asked yet, so there is nobody still to choose.
		await expect(canvas.queryByText("Members still have to choose")).toBeNull();
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const LoadFailed = meta.story({
	args: {
		state: { pending: false, status: "error", error: new Error("Unavailable"), onRetry: fn() },
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		const { state } = args;
		if (state.status !== "error") {
			throw new Error("This story is not in the error state.");
		}
		await expect(state.onRetry).toHaveBeenCalledTimes(1);
	},
});
export const Configured = meta.story({
	args: { state: { ...ready, settings: configured, links: setupLinks([slack, outline]) } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: SWITCH })).toBeChecked();
	},
});
export const EditAndDiscard = meta.story({
	play: async ({ canvas, userEvent }) => {
		const save = canvas.getByRole("button", { name: "Save onboarding settings" });
		await expect(save).toHaveAttribute(
			"data-agent-confirm",
			"Saves the onboarding settings of this workspace.",
		);
		const ask = canvas.getByRole("switch", { name: SWITCH });
		await expect(ask).toHaveAccessibleDescription(/finish it later in their settings/u);
		await expect(ask).toHaveAccessibleDescription(/Practice reviews do not wait for an answer/u);
		await expectGenuinelyDisabled(save);
		await userEvent.click(ask);
		await expect(save).toBeEnabled();
		await userEvent.click(canvas.getByRole("button", { name: "Discard changes" }));
		await expect(ask).not.toBeChecked();
		await expectGenuinelyDisabled(save);
	},
});
export const SaveRequiredLink = meta.story({
	...Configured.input,
	render: (args) => <AfterSave {...args} outcome={{ status: "saved" }} />,
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("checkbox", { name: "Outline" }));
		await userEvent.click(canvas.getByRole("button", { name: "Save onboarding settings" }));
		await expect(readyState(args.state).onSave).toHaveBeenCalledWith({
			enabled: true,
			revision: 1,
			requiredConnectionIds: [1, 2],
		});
		// The saved payload came back as the settings, so the form is pristine again and still shows it.
		await expect(canvas.getByRole("checkbox", { name: "Outline" })).toBeChecked();
		await expectGenuinelyDisabled(canvas.getByRole("button", { name: "Save onboarding settings" }));
	},
});
export const Saving = meta.story({
	render: (args) => <AfterSave {...args} outcome={{ status: "saving" }} />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("switch", { name: SWITCH }));
		await userEvent.click(canvas.getByRole("button", { name: "Save onboarding settings" }));
		await expect(canvas.getByRole("button", { name: "Saving…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expectGenuinelyDisabled(canvas.getByRole("button", { name: "Discard changes" }));
		await expectUnavailable(canvas.getByRole("switch", { name: SWITCH }));
	},
});
export const SaveFailed = meta.story({
	render: (args) => (
		<AfterSave
			{...args}
			outcome={{ status: "error", message: "Onboarding settings changed. Reload before saving." }}
		/>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("switch", { name: SWITCH }));
		await userEvent.click(canvas.getByRole("button", { name: "Save onboarding settings" }));
		const alert = canvas.getByRole("alert");
		await expect(alert).toHaveTextContent("We could not save onboarding settings");
		await expect(alert).toHaveTextContent("Onboarding settings changed. Reload before saving.");
		// The draft survives the failure, so the reader can retry without redoing it.
		await expect(canvas.getByRole("switch", { name: SWITCH })).toBeChecked();
		await expect(canvas.getByRole("button", { name: "Save onboarding settings" })).toBeEnabled();
		// The failure was about that draft; discarding it takes the alert with it.
		await userEvent.click(canvas.getByRole("button", { name: "Discard changes" }));
		await expect(canvas.queryByRole("alert")).toBeNull();
	},
});
export const Conflicted = meta.story({
	...Configured.input,
	render: (args) => <ChangedElsewhere {...args} />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("checkbox", { name: "Outline" }));
		const conflict = "Someone changed these settings while you were editing";
		await expectAlertUpdate(canvas, conflict, async () =>
			userEvent.click(canvas.getByRole("button", { name: "Change settings elsewhere" })),
		);
		const region = canvas.getByText(conflict).closest('[role="status"]');
		const save = canvas.getByRole("button", { name: "Save onboarding settings" });
		await expectGenuinelyDisabled(save);
		// Out of the tab order, so the reason has to reach a reader through the description.
		await expect(save).toHaveAccessibleDescription(/Someone changed these settings/u);
		await userEvent.click(canvas.getByRole("button", { name: "Load current settings" }));
		await expect(canvas.getByRole("checkbox", { name: "Outline" })).toBeChecked();
		await expect(canvas.getByRole("checkbox", { name: "Slack" })).not.toBeChecked();
		await expect(canvas.getAllByRole("status")).toContain(region);
		await expect(region).toBeEmptyDOMElement();
		const ask = canvas.getByRole("switch", { name: SWITCH });
		await expect(ask).toBeChecked();
		// The button just pressed left with its alert; focus went to the form, not the body.
		await expect(document.activeElement).toBe(ask);
	},
});
export const UnavailableRequirement = meta.story({
	args: {
		state: {
			...ready,
			settings: { ...settings, requiredConnectionIds: [1] },
			links: setupLinks([
				{ ...slack, teamName: undefined, available: false },
				{ ...outline, available: false },
			]),
		},
	},
	play: async ({ canvas }) => {
		const required = canvas.getByRole("checkbox", { name: "Slack" });
		await expect(required).toBeChecked();
		await expect(required).toBeEnabled();
		await expect(required).toHaveAccessibleDescription(
			"Unavailable. Repair it under Integrations or clear this requirement.",
		);
		const unrequired = canvas.getByRole("checkbox", { name: "Outline" });
		await expectUnavailable(unrequired);
		await expect(unrequired).toHaveAccessibleDescription(
			"Unavailable. Repair it under Integrations before requiring it.",
		);
	},
});
export const NarrowViewport = meta.story({
	args: {
		state: {
			...ready,
			settings: { ...configured, enabled: false },
			links: setupLinks([
				{ ...slack, teamName: "Platform engineering and developer experience guild, EMEA region" },
				outline,
			]),
		},
	},
	globals: { viewport: { value: "reflow", isRotated: false } },
	parameters: { chromatic: { viewports: [320] } },
	play: async () => {
		// A viewport global that stops applying leaves the overflow check passing at full width.
		await expect(window.innerWidth).toBe(320);
		await expectNoPageOverflow();
	},
});
export const Dark = meta.story({ ...Configured.input, globals: { theme: "dark" } });

export const RemovedIntegration = meta.story({
	args: {
		state: {
			...ready,
			settings: { ...settings, requiredConnectionIds: [1] },
			links: setupLinks([
				{ ...slack, reference: { availability: "UNAVAILABLE" }, available: false },
			]),
		},
	},
	play: async ({ canvas, userEvent }) => {
		const requirement = canvas.getByRole("checkbox", { name: "Unavailable integration" });
		await expect(requirement).toBeChecked();
		await expect(canvas.queryByText("Engineering")).toBeNull();
		await userEvent.click(requirement);
		await expect(requirement).not.toBeChecked();
		await expectUnavailable(requirement);
	},
});
