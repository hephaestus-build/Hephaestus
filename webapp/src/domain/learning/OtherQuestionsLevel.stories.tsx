import { expect, fn, userEvent, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { withPageBehind } from "@/stories/decorators";
import { InLevelStack } from "@/stories/level-stack";
import { settledDrawerPanel } from "@/stories/overlay";
import { Stateful } from "@/stories/stateful";

import { clearComments, ExampleChecks, noFindings, storyReader } from "./competency-examples";
import { storyLink } from "./learning-examples";
import { OtherQuestionsLevel } from "./OtherQuestionsLevel";

/** The level has no page of its own, so each story mounts a real drawer over a page. */
const meta = preview.meta({
	play: async () => {
		await expect(await settledDrawerPanel()).toBeVisible();
	},
	component: OtherQuestionsLevel,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withPageBehind],
	args: {
		reader: storyReader,
		state: { status: "ready" },
		path: { behind: [{ label: "Profile", depth: 0 }], onClose: fn() },
		scope: "me",
		questions: [clearComments],
		renderChecks: (key) => <ExampleChecks questionKey={key} />,
		findings: noFindings,
	},
	argTypes: {
		state: { control: false },
		path: { control: false },
		renderChecks: { control: false },
	},
	render: (args) => (
		<InLevelStack entry={{ kind: "learning", id: "other-questions" }} path={args.path}>
			{(level) => <OtherQuestionsLevel {...args} {...level} />}
		</InLevelStack>
	),
	tags: ["drawer-level"],
});

export const Default = meta.story({
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { name: "Other questions" })).toBeVisible();
		await expect(
			within(panel.getByRole("button", { name: /How clear is each review comment/u })).getByText(
				"Going well",
			),
		).toBeVisible();
	},
});

/** A feedback card can be about a question that names no practice. One line leads to it. */
export const WithAnOpenFeedbackCard = meta.story({
	args: { feedback: { open: 2, link: storyLink("from-hephaestus") } },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("link", { name: "2 open feedback cards" })).toHaveAttribute(
			"href",
			"#from-hephaestus",
		);
	},
});

export const Loading = meta.story({
	args: { questions: [], state: { status: "loading" } },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await waitFor(async () =>
			expect(panel.getByRole("status")).toHaveTextContent("Loading questions and Findings"),
		);
	},
});

export const LoadFailed = meta.story({
	args: {
		questions: [],
		state: {
			status: "error",
			pending: false,
			error: null,
			onRetry: fn(),
		},
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("We could not load these questions")).toBeVisible();
	},
});

/** After Retry loads the level, focus goes to the heading of the questions. */
export const FocusAfterRetry = meta.story({
	render: (args) => (
		<Stateful initial={false}>
			{(loaded, setLoaded) => (
				<InLevelStack entry={{ kind: "learning", id: "other-questions" }} path={args.path}>
					{(level) => (
						<OtherQuestionsLevel
							{...args}
							{...level}
							state={
								loaded
									? { status: "ready" }
									: {
											status: "error",
											pending: false,
											error: null,
											onRetry: () => setLoaded(true),
										}
							}
						/>
					)}
				</InLevelStack>
			)}
		</Stateful>
	),
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await userEvent.click(panel.getByRole("button", { name: /retry/iu }));
		await waitFor(async () =>
			expect(panel.getByRole("heading", { name: "Questions" })).toHaveFocus(),
		);
	},
});
