import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";
import { withWidePage } from "@/stories/decorators";
import { expectSettledVisible } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";
import { expectGenuinelyDisabled } from "@/test/controls";
import {
	buildFeedbackModeFixture,
	type FeedbackModeFixture,
	type GroupSpec,
	scaleFixture,
} from "./fixtures";
import { PracticeFeedbackModePage } from "./PracticeFeedbackModePage";

const from = ({ settings, rollup, groups, practices }: FeedbackModeFixture) => ({
	settings,
	tree: { status: "ready" as const, rollup, groups, practices },
});

const smallGroups: GroupSpec[] = [
	{
		slug: "pull-request-hygiene",
		name: "Pull request hygiene",
		practices: [
			{
				name: "States the motivation",
				whyItMatters:
					"Your reviewer was not in your head when you wrote the code. A sentence on why you made the change spares them from reverse-engineering your intent from the diff.",
			},
			{ name: "Links the issue it closes", override: "OFF" },
		],
	},
	{
		slug: "testing",
		name: "Testing",
		override: "OFF",
		practices: [{ name: "Covers the new branch" }, { name: "Names what it asserts" }],
	},
	{
		slug: null,
		name: null,
		practices: [{ name: "Handles the error state" }],
	},
];

const small = buildFeedbackModeFixture({ groups: smallGroups });

/** The workspace chose Off, so choosing Automatic anywhere asks first. */
const smallOff = buildFeedbackModeFixture({ workspaceDefault: "OFF", groups: smallGroups });

const chosenByTheWorkspace = buildFeedbackModeFixture({
	workspaceDefault: "OFF",
	groups: [
		{
			slug: "pull-request-hygiene",
			name: "Pull request hygiene",
			practices: [{ name: "States the motivation" }, { name: "Links the issue it closes" }],
		},
	],
});

function workCopyGroups() {
	return [
		{
			slug: "pull-request-hygiene",
			name: "Pull request hygiene",
			practices: [{ name: "States the motivation" }],
		},
	];
}

const workCopyOff = buildFeedbackModeFixture({
	workCopy: false,
	groups: [
		{
			slug: "pull-request-hygiene",
			name: "Pull request hygiene",
			override: "AUTOMATIC",
			practices: [{ name: "States the motivation" }],
		},
	],
});

const groupTurnedItOff = buildFeedbackModeFixture({
	groups: [
		{
			slug: "pull-request-hygiene",
			name: "Pull request hygiene",
			override: "AUTOMATIC",
			workCopy: false,
			practices: [{ name: "States the motivation" }],
		},
	],
});

const oneDescribedAndOneBare = buildFeedbackModeFixture({
	groups: [
		{
			slug: "documentation",
			name: "Documentation",
			practices: [
				{
					name: "Explains the trade-off it chose",
					kind: "docs.document",
					whyItMatters:
						"A decision without its alternatives reads as arbitrary six months later. Naming what you did not do is what lets the next person tell a considered choice from an accident.",
				},
				{ name: "Written by hand, and says nothing more" },
			],
		},
	],
});

const oneDescribedPractice = buildFeedbackModeFixture({
	groups: [
		{
			slug: "documentation",
			name: "Documentation",
			practices: [
				{
					name: "Explains the trade-off it chose",
					kind: "docs.document",
					whyItMatters: "A decision without its alternatives reads as arbitrary six months later.",
				},
			],
		},
	],
});

const nothingSetByHand = buildFeedbackModeFixture({
	groups: [{ slug: "testing", name: "Testing", practices: [{ name: "Covers the new branch" }] }],
});

const notReviewedByHephaestus = buildFeedbackModeFixture({
	groups: [
		{
			slug: "observability",
			name: "Observability",
			practices: [
				{ name: "Alerts a human on failure", reviewedBy: "PEOPLE" },
				{ name: "Names the owner of each alert", reviewedBy: "NOBODY" },
			],
		},
	],
});

const offByGroup = buildFeedbackModeFixture({
	groups: [
		{
			slug: "testing",
			name: "Testing",
			override: "OFF",
			practices: [
				{ name: "Covers the new branch" },
				{ name: "Names what it asserts", override: "OFF" },
			],
		},
	],
});

/** The upgraded pilot: every practice carries its own Automatic, so neither default reaches one. */
const everyPracticeSetByHand = buildFeedbackModeFixture({
	workspaceDefault: "AUTOMATIC",
	groups: [
		{
			slug: "packaging",
			name: "Packaging work for review",
			practices: [
				{ name: "Keep the change reviewable", override: "AUTOMATIC" },
				{ name: "Write commit subjects that explain", override: "AUTOMATIC" },
			],
		},
	],
});

const noPractices = buildFeedbackModeFixture({ groups: [] });

const atScale = scaleFixture();

const idle = {
	workspace: false,
	groupSlugs: new Set<string>(),
	practiceSlugs: new Set<string>(),
	bulk: null,
};

const meta = preview.meta({
	component: PracticeFeedbackModePage,
	parameters: {
		layout: "padded",
		chromatic: { viewports: [320, 1440] },
	},
	globals: { viewport: { value: "reflow" } },
	args: {
		workspaceSlug: "demo",
		...from(small),
		pending: idle,
		overridesOnly: false,
		onOverridesOnlyChange: fn(),
		onSetWorkspaceDefault: fn(),
		onClearWorkspaceDefault: fn(),
		onSetWorkspaceWorkCopy: fn(),
		onSetSending: fn(),
		onClearDeliverToMerged: fn(),
		onSetGroupFeedbackMode: fn(),
		onClearGroupFeedbackMode: fn(),
		onSetGroupWorkCopy: fn(),
		onSetPracticeFeedbackMode: fn(),
		onClearPracticeFeedbackMode: fn(),
		onSetPracticeWorkCopy: fn(),
		onBulkSetFeedbackMode: fn(),
		onBulkSetReviewer: fn(),
	},
	decorators: [withWidePage],
	tags: ["autodocs"],
	render: (args) => (
		<Stateful initial={args.overridesOnly}>
			{(overridesOnly, setOverridesOnly) => (
				<PracticeFeedbackModePage
					{...args}
					overridesOnly={overridesOnly}
					onOverridesOnlyChange={(next) => {
						args.onOverridesOnlyChange(next);
						setOverridesOnly(next);
					}}
				/>
			)}
		</Stateful>
	),
});

export const WorkspaceDefaultUnset = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Workspace default" })).toBeVisible();
		await expect(canvas.getByText("Not chosen yet, so Automatic applies.")).toBeVisible();
		const ladder = canvas.getByRole("radiogroup", { name: "Workspace feedback mode" });
		await expect(within(ladder).getByRole("radio", { name: "Off" })).toBeVisible();
		await expect(canvas.getByText(/It does not decide what Hephaestus reviews\./u)).toBeVisible();
		await expectNoPageOverflow();
	},
});

/** One tab answers when feedback reaches developers: the mode, then whether it is sent at all. */
export const SendingUnderTheWorkspaceDefault = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const headings = canvas.getAllByRole("heading", { level: 2 }).map((h) => h.textContent);
		await expect(headings.slice(0, 2)).toEqual(["Workspace default", "Sending feedback"]);
		await userEvent.click(canvas.getByRole("switch", { name: "Send feedback" }));
		await expect(args.onSetSending).toHaveBeenCalledWith({ deliveryStatus: "PAUSED" });
	},
});

export const WorkspaceDefaultSet = meta.story({
	args: from(chosenByTheWorkspace),
	play: async ({ args, canvas, userEvent }) => {
		await expect(
			within(canvas.getByRole("radiogroup", { name: "Workspace feedback mode" })).getByRole(
				"radio",
				{ name: "Off" },
			),
		).toBeChecked();

		await expect(
			canvas.getByRole("button", { name: "Use the default feedback mode for the workspace" }),
		).toHaveAttribute(
			"data-agent-confirm",
			"Removes the feedback mode that is set here, so it follows the default again.",
		);
		await userEvent.click(
			canvas.getByRole("button", { name: "Use the default feedback mode for the workspace" }),
		);
		await expect(args.onClearWorkspaceDefault).toHaveBeenCalled();
	},
});

/** The workspace, a group and a practice each show whether a copy may appear on the work. */
export const PostOnTheWork = meta.story({
	args: from(buildFeedbackModeFixture({ groups: workCopyGroups() })),
	play: async ({ args, canvas, userEvent }) => {
		const workspace = canvas.getByRole("switch", { name: "Post on the work for the workspace" });
		await expect(workspace).toBeChecked();
		await userEvent.click(workspace);
		await expect(args.onSetWorkspaceWorkCopy).toHaveBeenCalledWith(false);
		// The switch shows the saved choice until the server answers.
		await expect(workspace).toBeChecked();
	},
});

/** With the workspace off, no group or practice can turn it on. Each shows off, with the reason. */
export const PostOnTheWorkOffForTheWorkspace = meta.story({
	args: from(workCopyOff),
	play: async ({ args, canvas, userEvent }) => {
		await expect(
			canvas.getByRole("switch", { name: "Post on the work for the workspace" }),
		).not.toBeChecked();
		const group = canvas.getByRole("switch", { name: "Post on the work for Pull request hygiene" });
		await expect(group).not.toBeChecked();
		await expect(group).toBeDisabled();
		await expect(
			canvas.getAllByText("Off for the workspace. Turn it on there first.").length,
		).toBeGreaterThan(0);
		await userEvent.click(canvas.getByRole("button", { name: /^Pull request hygiene/u }));
		const practice = await canvas.findByRole("switch", {
			name: "Post on the work for States the motivation",
		});
		await expect(practice).not.toBeChecked();
		await expect(practice).toBeDisabled();
		await expect(args.onSetGroupWorkCopy).not.toHaveBeenCalled();
	},
});

/** A group that turned it off for itself keeps its practices off, whatever they choose. */
export const PostOnTheWorkOffForTheGroup = meta.story({
	args: from(groupTurnedItOff),
	play: async ({ canvas, userEvent }) => {
		await expect(
			canvas.getByRole("switch", { name: "Post on the work for Pull request hygiene" }),
		).not.toBeChecked();
		await userEvent.click(canvas.getByRole("button", { name: /^Pull request hygiene/u }));
		const practice = await canvas.findByRole("switch", {
			name: "Post on the work for States the motivation",
		});
		await expect(practice).toBeDisabled();
		await expect(canvas.getByText("Off for its group. Turn it on there first.")).toBeVisible();
	},
});

export const PostOnTheWorkSavesTheChange = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	args: from(buildFeedbackModeFixture({ groups: workCopyGroups() })),
	play: async ({ args, canvas, userEvent }) => {
		const group = canvas.getByRole("switch", { name: "Post on the work for Pull request hygiene" });
		// A group that follows the workspace default saves today's mode as its own with the switch.
		await expect(group).toHaveAccessibleDescription(
			"This also sets Pull request hygiene to Automatic, so it stops following the workspace default.",
		);
		await userEvent.click(group);
		await expect(args.onSetGroupWorkCopy).toHaveBeenCalledWith(
			expect.objectContaining({ slug: "pull-request-hygiene" }),
			false,
		);
		await userEvent.click(canvas.getByRole("button", { name: /^Pull request hygiene/u }));
		const practice = await canvas.findByRole("switch", {
			name: "Post on the work for States the motivation",
		});
		// The group sets no mode, so the practice follows the workspace default, and the sentence says that.
		await expect(practice).toHaveAccessibleDescription(
			"This also sets States the motivation to Automatic, so it stops following the workspace default.",
		);
		await userEvent.click(practice);
		await expect(args.onSetPracticeWorkCopy).toHaveBeenCalledWith(
			expect.objectContaining({ slug: "pull-request-hygiene-states-the-motivation" }),
			false,
		);
	},
});

export const GroupSetByHand = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const testing = canvas.getByRole("radiogroup", {
			name: "Feedback mode for Testing",
		});
		await expect(within(testing).getByRole("radio", { name: "Off" })).toBeChecked();
		await userEvent.click(within(testing).getByRole("radio", { name: "Automatic" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		await expect(args.onSetGroupFeedbackMode).not.toHaveBeenCalled();
		await userEvent.click(dialog.getByRole("button", { name: "Send automatically" }));
		await expect(args.onSetGroupFeedbackMode).toHaveBeenCalledWith("testing", "AUTOMATIC");

		const unassigned = canvas.getByText("Unassigned").closest('[data-slot="accordion-item"]');
		if (!(unassigned instanceof HTMLElement)) {
			throw new Error("No-group group not rendered");
		}
		await expect(within(unassigned).getByText("Follows the workspace default")).toBeVisible();
		await expect(
			within(unassigned).queryByRole("radiogroup", { name: /Feedback mode for/u }),
		).not.toBeInTheDocument();
	},
});

export const WorkspaceAutomaticCanBeCancelled = meta.story({
	args: from(smallOff),
	play: async ({ args, canvas, userEvent }) => {
		const workspace = canvas.getByRole("radiogroup", {
			name: "Workspace feedback mode",
		});
		await userEvent.click(within(workspace).getByRole("radio", { name: "Automatic" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		await userEvent.click(dialog.getByRole("button", { name: "Cancel" }));
		await expect(args.onSetWorkspaceDefault).not.toHaveBeenCalled();
	},
});

export const PracticeAutomaticRequiresConfirmation = meta.story({
	args: from(smallOff),
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Pull request hygiene/u }));
		const row = canvas.getByText("States the motivation").closest("li");
		if (!(row instanceof HTMLElement)) {
			throw new Error("Practice row not rendered");
		}
		await userEvent.click(within(row).getByRole("radio", { name: "Automatic" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		await expect(args.onSetPracticeFeedbackMode).not.toHaveBeenCalled();
		await userEvent.click(dialog.getByRole("button", { name: "Send automatically" }));
		await expect(args.onSetPracticeFeedbackMode).toHaveBeenCalledWith(
			"pull-request-hygiene-states-the-motivation",
			"AUTOMATIC",
		);
	},
});

export const PracticeSetByHandWithReset = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Pull request hygiene/u }));
		const row = canvas.getByText("Links the issue it closes").closest("li");
		if (!(row instanceof HTMLElement)) {
			throw new Error("Practice row not rendered");
		}

		await expect(within(row).getByText("Set here.")).toBeVisible();
		await expect(
			within(row).getByRole("radiogroup", {
				name: "Feedback mode for Links the issue it closes",
			}),
		).toBeVisible();

		const sibling = canvas.getByText("States the motivation").closest("li");
		if (!(sibling instanceof HTMLElement)) {
			throw new Error("Sibling row not rendered");
		}
		await expect(within(sibling).getByText(/^Follows/u)).toBeVisible();

		await userEvent.click(
			within(row).getByRole("button", {
				name: /Use the default feedback mode for Links the issue it closes/u,
			}),
		);
		await expect(args.onClearPracticeFeedbackMode).toHaveBeenCalledWith(
			"pull-request-hygiene-links-the-issue-it-closes",
		);
	},
});

export const PracticeContext = meta.story({
	args: from(oneDescribedAndOneBare),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Documentation/u }));

		const described = canvas.getByText("Explains the trade-off it chose").closest("li");
		if (!(described instanceof HTMLElement)) {
			throw new Error("Practice row not rendered");
		}
		await expect(within(described).getByText("Document")).toBeVisible();
		await expect(
			within(described).queryByText(/reads as arbitrary six months later/u),
		).not.toBeInTheDocument();

		await userEvent.hover(
			within(described).getByRole("link", { name: "Explains the trade-off it chose" }),
		);
		await expectSettledVisible(await screen.findByText(/reads as arbitrary six months later/u));

		const bare = canvas.getByText("Written by hand, and says nothing more").closest("li");
		if (!(bare instanceof HTMLElement)) {
			throw new Error("Bare row not rendered");
		}
		await expect(within(bare).getByText("Pull or merge request")).toBeVisible();
		await expect(
			within(bare).getByRole("link", { name: "Written by hand, and says nothing more" }),
		).not.toHaveAttribute("data-slot", "hover-card-trigger");
		await expectNoPageOverflow();
	},
});

export const PracticeDetailOnKeyboardFocus = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	args: from(oneDescribedPractice),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Documentation/u }));
		const link = canvas.getByRole("link", { name: "Explains the trade-off it chose" });

		await expect(
			screen.queryByText(/reads as arbitrary six months later/u),
		).not.toBeInTheDocument();
		// The card opens on focus-visible; reach it by keyboard rather than programmatic focus.
		for (let step = 0; step < 12 && document.activeElement !== link; step += 1) {
			await userEvent.tab();
		}
		await expect(link).toHaveFocus();
		await expectSettledVisible(await screen.findByText(/reads as arbitrary six months later/u));
	},
});

export const SetByHandOnly = meta.story({
	args: { overridesOnly: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Links the issue it closes")).toBeVisible();
		await expect(canvas.queryByText("States the motivation")).not.toBeInTheDocument();
		await expect(canvas.getByRole("button", { name: /^Testing/u })).toBeVisible();
		await expect(canvas.getByText("No practices here were set by hand")).toBeVisible();
		await expect(canvas.queryByText("Handles the error state")).not.toBeInTheDocument();
	},
});

export const SetByHandOnlyEmpty = meta.story({
	args: { overridesOnly: true, ...from(nothingSetByHand) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Nothing was set by hand")).toBeVisible();
	},
});

export const BulkSet = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Pull request hygiene/u }));
		await userEvent.click(
			canvas.getByRole("button", { name: /Select all 2 practices in Pull request hygiene/u }),
		);
		await expect(canvas.getByText("2 practices selected")).toBeVisible();

		await userEvent.click(canvas.getByRole("button", { name: "Change selected practices" }));
		const menu = within(await screen.findByRole("menu"));
		await userEvent.click(await menu.findByRole("menuitem", { name: "Off" }));
		await expect(args.onBulkSetFeedbackMode).toHaveBeenCalledWith(
			[
				"pull-request-hygiene-states-the-motivation",
				"pull-request-hygiene-links-the-issue-it-closes",
			],
			"OFF",
		);
	},
});

const SELECTED_HYGIENE = [
	"pull-request-hygiene-states-the-motivation",
	"pull-request-hygiene-links-the-issue-it-closes",
];

export const BulkReviewedByNobody = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Pull request hygiene/u }));
		await userEvent.click(
			canvas.getByRole("button", { name: /Select all 2 practices in Pull request hygiene/u }),
		);
		await userEvent.click(canvas.getByRole("button", { name: "Change selected practices" }));
		const menu = within(await screen.findByRole("menu"));
		await userEvent.click(await menu.findByRole("menuitem", { name: "Nobody" }));
		await expect(args.onBulkSetReviewer).toHaveBeenCalledWith(SELECTED_HYGIENE, { by: "NOBODY" });
	},
});

export const BulkReviewedByPeopleAsksForAReason = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Pull request hygiene/u }));
		await userEvent.click(
			canvas.getByRole("button", { name: /Select all 2 practices in Pull request hygiene/u }),
		);
		await userEvent.click(canvas.getByRole("button", { name: "Change selected practices" }));
		const menu = within(await screen.findByRole("menu"));
		await userEvent.click(await menu.findByRole("menuitem", { name: "People" }));

		const dialog = within(await screen.findByRole("alertdialog"));
		const confirm = dialog.getByRole("button", { name: "Let people review them" });
		await expectGenuinelyDisabled(confirm);
		const reason = dialog.getByLabelText(/Why do people review them\?/u);
		await userEvent.type(reason, "   ");
		await expectGenuinelyDisabled(confirm);
		await userEvent.clear(reason);
		await userEvent.type(reason, "Mentors review these in class.");
		await userEvent.click(confirm);
		await expect(args.onBulkSetReviewer).toHaveBeenCalledWith(SELECTED_HYGIENE, {
			by: "PEOPLE",
			reason: "Mentors review these in class.",
		});
	},
});

export const BulkReviewedByPeopleCancelled = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Pull request hygiene/u }));
		await userEvent.click(
			canvas.getByRole("button", { name: /Select all 2 practices in Pull request hygiene/u }),
		);
		await userEvent.click(canvas.getByRole("button", { name: "Change selected practices" }));
		const menu = within(await screen.findByRole("menu"));
		await userEvent.click(await menu.findByRole("menuitem", { name: "People" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		await userEvent.click(dialog.getByRole("button", { name: "Cancel" }));
		await expect(args.onBulkSetReviewer).not.toHaveBeenCalled();
	},
});

export const BulkAutomaticRequiresConfirmation = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Pull request hygiene/u }));
		await userEvent.click(
			canvas.getByRole("button", { name: /Select all 2 practices in Pull request hygiene/u }),
		);
		await userEvent.click(canvas.getByRole("button", { name: "Change selected practices" }));
		await userEvent.click(
			within(await screen.findByRole("menu")).getByRole("menuitem", {
				name: "Automatic",
			}),
		);

		const dialog = within(await screen.findByRole("alertdialog"));
		await expect(args.onBulkSetFeedbackMode).not.toHaveBeenCalled();

		await userEvent.click(dialog.getByRole("button", { name: "Send automatically" }));
		await expect(args.onBulkSetFeedbackMode).toHaveBeenCalledWith(
			[
				"pull-request-hygiene-states-the-motivation",
				"pull-request-hygiene-links-the-issue-it-closes",
			],
			"AUTOMATIC",
		);
	},
});

export const BulkClearToInherited = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Pull request hygiene/u }));
		await userEvent.click(
			canvas.getByRole("checkbox", { name: "Select Links the issue it closes" }),
		);
		await expect(canvas.getByText("1 practice selected")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Change selected practices" }));
		const menu = within(await screen.findByRole("menu"));
		await userEvent.click(
			await menu.findByRole("menuitem", { name: "Use the inherited feedback mode" }),
		);
		await expect(args.onBulkSetFeedbackMode).toHaveBeenCalledWith(
			["pull-request-hygiene-links-the-issue-it-closes"],
			null,
		);
	},
});

export const BulkInFlight = meta.story({
	args: { pending: { ...idle, bulk: { done: 7, total: 24 } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Changing 7 of 24…")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Change selected practices" })).toBeDisabled();
	},
});

export const AtScale = meta.story({
	args: from(atScale),
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				/^100 practices: 5 set to off and 95 set to automatic\. 2 practices and 2 groups set by hand\.$/u,
			),
		).toBeVisible();
		await expect(
			canvas
				.getAllByRole("radiogroup")
				.filter((group) => !group.matches("[data-slot=segmented-control]")),
		).toHaveLength(26);
		await expect(canvas.queryByRole("checkbox", { name: /^Select /u })).not.toBeInTheDocument();
		await expectNoPageOverflow();
	},
});

export const DecisionsShareOneColumn = meta.story({
	args: from(atScale),
	globals: { viewport: { value: "desktop" } },
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ canvas, userEvent }) => {
		// Assert the desktop breakpoint; a narrow layout would align every ladder regardless of the grid.
		await expect(window.innerWidth).toBeGreaterThanOrEqual(640);

		await userEvent.click(canvas.getByRole("button", { name: /^Pull request hygiene/u }));

		const lefts = canvas
			.getAllByRole("radiogroup", { name: /^Feedback mode for /u })
			.map((group) => Math.round(group.getBoundingClientRect().left));

		await expect(lefts.length).toBeGreaterThan(25);
		await expect(Math.max(...lefts) - Math.min(...lefts)).toBeLessThanOrEqual(2);
	},
});

/**
 * A group whose practices are all set by hand: its own setting reaches none of them, and the page
 * says so beside it with the way back. At desktop width the three mode names fit whole.
 */
export const EveryPracticeSetByHand = meta.story({
	args: from(everyPracticeSetByHand),
	globals: { viewport: { value: "desktop" } },
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.queryByText("Follows the workspace default")).not.toBeInTheDocument();
		await expect(
			canvas.getByText(/All 2 practices are set by hand, so this group setting has no effect\./u),
		).toBeVisible();

		const ladder = canvas.getByRole("radiogroup", {
			name: "Feedback mode for Packaging work for review",
		});
		for (const name of ["Off", "Automatic"]) {
			const label = within(ladder).getByText(name);
			await expect(label.scrollWidth).toBeLessThanOrEqual(label.clientWidth);
		}

		await expect(
			canvas.getByRole("button", {
				name: "Reset them to follow it: the practices in Packaging work for review, to this group setting",
			}),
		).toHaveAttribute(
			"data-agent-confirm",
			"Resets every practice in Packaging work for review to follow this group setting.",
		);
		await userEvent.click(
			canvas.getByRole("button", {
				name: "Reset them to follow it: the practices in Packaging work for review, to this group setting",
			}),
		);
		await expect(args.onBulkSetFeedbackMode).toHaveBeenCalledWith(
			everyPracticeSetByHand.practices.map((practice) => practice.slug),
			null,
		);
	},
});

export const AtScaleSetByHandOnly = meta.story({
	args: { overridesOnly: true, ...from(atScale) },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("checkbox", { name: /^Select /u })).toHaveLength(2);
		await expect(canvas.getByText(/^Security: links the issue it closes/u)).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const OffDirectAndInherited = meta.story({
	args: from(offByGroup),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Testing\b/u }));
		const off =
			"Off stops feedback on the work, on practice pages, and in conversation. Reviews still run and record observations.";
		const inherited = canvas.getByText("Covers the new branch").closest("li");
		const direct = canvas.getByText("Names what it asserts").closest("li");
		if (!(inherited instanceof HTMLElement) || !(direct instanceof HTMLElement)) {
			throw new Error("Practice rows not rendered");
		}
		await expect(within(inherited).getByText("Follows Testing")).toBeVisible();
		await expect(within(inherited).getByText(off)).toBeVisible();
		await expect(within(direct).getByText("Set here.")).toBeVisible();
		await expect(within(direct).getByText(off)).toBeVisible();
	},
});

export const NotReviewedByHephaestus = meta.story({
	args: from(notReviewedByHephaestus),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Observability/u }));
		await expect(
			canvas.getByText(/^Reviewed by: People\. Only the team knows which incidents/u),
		).toBeVisible();
		await expect(
			canvas.getByText(
				/^Reviewed by: Nobody\. This practice offers guidance without automated review\./u,
			),
		).toBeVisible();
		await expect(
			canvas.getAllByText(
				/Hephaestus does not review it, which is separate from feedback mode Off\./u,
			),
		).toHaveLength(2);
		await expect(
			canvas.getByRole("radiogroup", { name: "Feedback mode for Alerts a human on failure" }),
		).toBeVisible();
	},
});

/** A stopped practice keeps its feedback mode, so its row says that it is stopped. */
export const StoppedPractice = meta.story({
	args: from({
		...notReviewedByHephaestus,
		practices: notReviewedByHephaestus.practices.map((practice, index) =>
			index === 0 ? { ...practice, state: "STOPPED" as const } : practice,
		),
	}),
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Observability/u }));
		await expect(canvas.getAllByText("Stopped")).toHaveLength(1);
	},
});

export const PracticesLoading = meta.story({
	args: { tree: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("radiogroup", { name: "Workspace feedback mode" })).toBeVisible();
		await expect(canvas.getByRole("switch", { name: "Send feedback" })).toBeVisible();
		await expect(
			canvas.queryByRole("radiogroup", { name: "Filter practices" }),
		).not.toBeInTheDocument();
	},
});

const retryPractices = fn();

/** A failed practice list keeps the workspace settings: pause and resume never wait on it. */
export const PracticesLoadFailed = meta.story({
	args: {
		tree: { pending: false, status: "error", error: { status: 503 }, onRetry: retryPractices },
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("We could not load the practices")).toBeVisible();
		await userEvent.click(canvas.getByRole("switch", { name: "Send feedback" }));
		await expect(args.onSetSending).toHaveBeenCalledWith({ deliveryStatus: "PAUSED" });
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retryPractices).toHaveBeenCalled();
	},
});

export const Empty = meta.story({
	args: from(noPractices),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No practices yet")).toBeVisible();
		await expect(canvas.getByText("No practices yet.")).toBeVisible();
		// Sending is a workspace setting, so it stays reachable before any practice exists.
		await expect(canvas.getByRole("switch", { name: "Send feedback" })).toBeVisible();
	},
});
