import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { Stateful } from "@/stories/stateful";
import { daysBefore } from "@/stories/story-clock";

import { ProductFeedbackSharingSetting } from "./ProductFeedbackSharingSetting";

const onChange = fn();

const ready = {
	status: "ready" as const,
	sharing: {
		filesToGitHub: true,
		publicRepository: "hephaestus-build/Hephaestus",
		allowPublic: true,
		mention: false,
		githubLogin: "octocat",
		decidedAt: daysBefore(3),
	},
	pending: false,
	onChange,
};

const meta = preview.meta({
	component: ProductFeedbackSharingSetting,
	render: ({ state }) => {
		if (state.status !== "ready") {
			return <ProductFeedbackSharingSetting state={state} />;
		}
		return (
			<Stateful initial={state.sharing}>
				{(sharing, setSharing) => (
					<ProductFeedbackSharingSetting
						state={{
							...state,
							sharing,
							onChange: (next) => {
								state.onChange(next);
								setSharing({ ...sharing, ...next });
							},
						}}
					/>
				)}
			</Stateful>
		);
	},
	args: {
		state: ready,
	},
});

/** Withdrawing is one press, and it keeps the mention choice as it was. */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("switch", { name: "Public GitHub issues" }));
		await expect(onChange).toHaveBeenCalledWith({ allowPublic: false, mention: false });
		const issues = canvas.getByRole("switch", { name: "Public GitHub issues" });
		await expect(issues).not.toBeChecked();
		await userEvent.click(issues);
		await expect(issues).toBeChecked();
		await expect(
			canvas.getByRole("switch", { name: "Mention @octocat on public issues" }),
		).not.toBeChecked();
	},
});

/** Before the first choice the mention is not offered, so a mention change cannot record "private". */
export const NotChosenYet = meta.story({
	args: {
		state: {
			status: "ready",
			sharing: {
				filesToGitHub: true,
				publicRepository: "hephaestus-build/Hephaestus",
				mention: false,
				githubLogin: "octocat",
			},
			pending: false,
			onChange,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", { name: "Public GitHub issues" })).not.toBeChecked();
		await expect(canvas.getAllByRole("switch")).toHaveLength(1);
	},
});

/** With no GitHub sign-in there is no account to mention, so the switch is not offered. */
export const WithoutGitHubAccount = meta.story({
	args: {
		state: {
			status: "ready",
			sharing: {
				filesToGitHub: true,
				publicRepository: "hephaestus-build/Hephaestus",
				allowPublic: false,
				mention: false,
			},
			pending: false,
			onChange,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("switch")).toHaveLength(1);
	},
});

/** Saving keeps keyboard focus and refuses a second change on either switch. */
export const Saving = meta.story({
	args: { state: { ...ready, pending: true } },
	play: async ({ canvas, userEvent }) => {
		const toggle = canvas.getByRole("switch", { name: "Public GitHub issues" });
		await expect(toggle).toHaveAttribute("aria-busy", "true");
		toggle.focus();
		await userEvent.keyboard(" ");
		await expect(toggle).toHaveFocus();
		await expect(onChange).not.toHaveBeenCalled();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
});

export const LoadError = meta.story({
	args: {
		state: {
			pending: false,
			status: "error",
			error: new TypeError("Failed to fetch"),
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("We could not load your choice about public issues"),
		).toBeVisible();
	},
});
