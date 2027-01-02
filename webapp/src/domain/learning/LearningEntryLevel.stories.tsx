import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { withPageBehind } from "@/stories/decorators";
import { InLevelStack } from "@/stories/level-stack";
import { settledDrawerPanel } from "@/stories/overlay";
import { expectNoPanelOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import {
	ExampleChecks,
	exampleFindings,
	forEveryone,
	noFindings,
	oneConcern,
	packaging,
	packagingQuestions,
	competencies,
	competenciesOfEveryone,
	scopeOneConcern,
	scopeTheChange,
	splitAPullRequest,
	storyLink,
	storyReader,
} from "./competency-examples";
import { LearningEntryLevel, type LearningEntryView } from "./LearningEntryLevel";

const ownLink = {
	entry: scopeTheChange,
	feedback: { open: 1, link: storyLink("from-hephaestus") },
};
// A type that names one field hides the link to the cards that the object still carries.
const hidesTheLink: { entry: LearningEntryView } = ownLink;

/** The level has no page of its own, so each story mounts a real drawer over a page. */
const meta = preview.meta({
	// A level slides in. The accessibility check reads it only after it has landed.
	play: async () => {
		await expect(await settledDrawerPanel()).toBeVisible();
	},
	component: LearningEntryLevel,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withPageBehind],
	args: {
		reader: storyReader,
		state: { status: "ready" },
		path: { behind: [{ label: "Profile", depth: 0 }], onClose: fn() },
		scope: "me",
		entry: packaging,
		questions: packagingQuestions,
		outcomes: competencies[0]?.outcomes,
		renderChecks: (key) => <ExampleChecks questionKey={key} />,
		findings: exampleFindings,
		entryLink: storyLink,
	},
	argTypes: {
		state: { control: false },
		path: { control: false },
		renderChecks: { control: false },
		entryLink: { control: false },
	},
	render: (args) => (
		<InLevelStack entry={{ kind: "learning", id: args.entry?.key ?? "missing" }} path={args.path}>
			{(level) => <LearningEntryLevel {...args} {...level} />}
		</InLevelStack>
	),
	tags: ["drawer-level"],
});

/** A competency for the reader: its learning outcomes, the questions, the Findings, and what to try. */
export const Competency = meta.story({
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { name: packaging.name })).toBeVisible();
		await expect(panel.getByText("Competency")).toBeVisible();
		// The ring counts the questions. The competency itself has no status.
		await expect(panel.getByText("5 questions")).toBeVisible();
		const [all] = panel.getAllByRole("list", { name: "Questions by status" });
		await expect(
			within(all ?? document.body)
				.getAllByRole("listitem")
				.map((item) => item.textContent),
		).toStrictEqual(["1Needs attention", "1Mixed", "2Going well", "1Not enough yet"]);
		await expect(
			within(panel.getByRole("list", { name: "Learning outcomes" })).getByRole("link", {
				name: /^I can explain what changed/u,
			}),
		).toHaveAttribute("href", "#explain-the-change");
		await expect(panel.getByRole("heading", { name: "Findings (2)" })).toBeVisible();
		const toTry = within(panel.getByRole("list", { name: "Try this" }));
		await expect(toTry.getByRole("link", { name: /^Split your next pull/u })).toHaveAttribute(
			"href",
			"#split-a-pull-request",
		);
		await expect(toTry.getByText("Activity")).toBeVisible();
		// A type that this build does not know shows by its name.
		await expect(toTry.getByText("Worked example")).toBeVisible();
	},
});

/** A question unfolds to its Checks inside the level. The level does not change. */
export const QuestionUnfolded = meta.story({
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await userEvent.click(panel.getByRole("button", { name: /keep to one concern/u }));
		await expect(await panel.findByRole("list", { name: "Checks: one-concern" })).toBeVisible();
	},
});

/**
 * A learning outcome: the competency it is part of, its own questions, and what to try. Nothing
 * says that the reader reached it.
 */
export const LearningOutcome = meta.story({
	args: { entry: scopeOneConcern, questions: [oneConcern], outcomes: undefined },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("Learning outcome")).toBeVisible();
		await expect(panel.getByText("Part of")).toBeVisible();
		await expect(panel.queryByRole("heading", { name: "Learning outcomes" })).toBeNull();
		await expect(panel.getByRole("list", { name: "Try this" })).toBeVisible();
		await expect(panel.queryByText(/reached|achieved|completed/iu)).toBeNull();
	},
});

/**
 * An activity starts with what to do and how the reader notices that it worked. No review asked
 * about it, so nothing says that questions are missing.
 */
export const Activity = meta.story({
	args: {
		entry: splitAPullRequest,
		questions: [],
		outcomes: undefined,
		findings: noFindings,
		page: (
			<p className="max-w-2xl text-sm">
				Open your last large pull request and write down each thing that it does. Move everything
				but the first into a branch of its own.
			</p>
		),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("About 20 minutes")).toBeVisible();
		await expect(panel.getByText("Helps with")).toBeVisible();
		await expect(
			panel.getAllByRole("heading", { level: 2 }).map((heading) => heading.textContent),
		).toStrictEqual(expect.arrayContaining(["What to do", "Done when", "What helps"]));
		await expect(panel.queryByRole("heading", { name: "Questions" })).toBeNull();
	},
});

/** A resource: what it helps with, what reviews asked about it, and its text. */
export const Practice = meta.story({
	args: {
		entry: scopeTheChange,
		questions: [oneConcern],
		outcomes: undefined,
		page: (
			<p className="max-w-2xl text-sm">
				A pull request that does one thing can be read with one question in mind. Move a rename or a
				dependency bump into a change of its own.
			</p>
		),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("Practice")).toBeVisible();
		await expect(panel.getByText("Helps with")).toBeVisible();
		await expect(panel.getByRole("link", { name: /^I can keep a pull request/u })).toHaveAttribute(
			"href",
			"#scope-one-concern",
		);
		await expect(panel.getByRole("heading", { name: "About" })).toBeVisible();
		await expect(panel.queryByRole("heading", { name: "Try this" })).toBeNull();
		// One question is its own summary: no ring repeats its row.
		await expect(panel.queryByRole("list", { name: "Questions by status" })).toBeNull();
	},
});

/**
 * A practice that helps with many competencies. Their links stand in the part that scrolls, so the
 * header stays short and the questions stay in reach on a phone.
 */
export const HelpsWithManyCompetencies = meta.story({
	args: {
		entry: {
			...scopeTheChange,
			helpsWith: [
				"Packaging work for review",
				"Acting on review feedback",
				"Testing your changes",
				"Inviting different views",
				"Keeping the history readable",
				"Planning work in small steps",
				"Writing for the next reader",
				"Handing work over",
			].map((name) => ({ key: name, kind: "OUTCOME", type: "COMPETENCY", name })),
		},
		questions: [oneConcern],
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		const drawer = await settledDrawerPanel();
		await expectNoPanelOverflow(drawer);
		const helpsWith = within(drawer).getByText("Helps with");
		await expect(helpsWith.closest("[data-slot=drawer-body]")).not.toBeNull();
	},
});

/** On the Profile, one line leads to the reader's open feedback cards about it. */
export const WithAnOpenFeedbackCard = meta.story({
	args: {
		entry: scopeTheChange,
		questions: [oneConcern],
		feedback: { open: 1, link: storyLink("from-hephaestus") },
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("link", { name: "1 open feedback card" })).toHaveAttribute(
			"href",
			"#from-hephaestus",
		);
	},
});

/** Everyone in the workspace: counts of Checks, no ring and never a status. */
export const Everyone = meta.story({
	args: {
		scope: "everyone",
		questions: forEveryone(packagingQuestions),
		outcomes: competenciesOfEveryone[0]?.outcomes,
		path: { behind: [{ label: "Reviews", depth: 0 }], onClose: fn() },
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(
			within(panel.getByRole("button", { name: /keep to one concern/u })).getByText("72 Checks"),
		).toBeVisible();
		await expect(panel.queryByRole("list", { name: "Questions by status" })).toBeNull();
		await expect(panel.queryByText("Going well")).toBeNull();
	},
});

/**
 * Data of everyone that carries a link to feedback cards against its type. The scope decides, so
 * the level of everyone shows no such link.
 */
export const EveryoneIgnoresFeedbackInTheData = meta.story({
	args: {
		...hidesTheLink,
		scope: "everyone",
		questions: forEveryone([oneConcern]),
		outcomes: undefined,
	},
	play: async ({ args }) => {
		await expect(args).toHaveProperty("feedback.open", 1);
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("72 Checks")).toBeVisible();
		await expect(panel.queryByRole("link", { name: /feedback card/u })).toBeNull();
	},
});

/** A question that comes twice counts once in the heading of the counts, as in the counts. */
export const AQuestionGivenTwice = meta.story({
	args: { questions: [...packagingQuestions, oneConcern] },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("5 questions")).toBeVisible();
		await expect(panel.getAllByRole("button", { name: /keep to one concern/u })).toHaveLength(1);
	},
});

/** A competency that no review has asked about yet, such as one that people assess themselves. */
export const NoEvidenceYet = meta.story({
	args: {
		entry: { ...packaging, name: "Inviting different views", helpedBy: [] },
		questions: [],
		outcomes: undefined,
		findings: noFindings,
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(
			panel.getByText("A question shows here after a review asks it about your work."),
		).toBeVisible();
		await expect(panel.getByText("No Findings yet.")).toBeVisible();
		await expect(panel.getByText("No activities or resources yet.")).toBeVisible();
		// Nothing to count, so no ring.
		await expect(panel.queryByText("0 questions")).toBeNull();
	},
});

/** An archived one still opens, because a Check or a Finding can name it. */
export const Archived = meta.story({
	args: { entry: { ...packaging, archived: true } },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("A workspace admin archived this.")).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { entry: undefined, questions: [], state: { status: "loading" } },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await waitFor(async () =>
			expect(panel.getByRole("status")).toHaveTextContent("Loading this page"),
		);
	},
});

/**
 * The level knows no name after a failed read: it says that it could not load, not that nothing is
 * there.
 */
export const LoadFailed = meta.story({
	args: {
		entry: undefined,
		questions: [],
		state: { status: "error", pending: false, error: null, onRetry: fn() },
	},
	play: async ({ args: { state } }) => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("We could not load this page")).toBeVisible();
		await expect(panel.queryByText(/not found|could not find/iu)).toBeNull();
		await userEvent.click(panel.getByRole("button", { name: /retry/iu }));
		await expect(state.status === "error" && state.onRetry).toHaveBeenCalledOnce();
	},
});

/**
 * The reader lost access, and the page still holds the entry and the questions of an earlier read.
 * Nothing of that read stays beside the refusal: not the name, the summary or the archive notice,
 * and not the counts, which are the reader's own.
 */
export const ARefusedReadShowsNothingOfTheEntry = meta.story({
	args: {
		entry: { ...packaging, archived: true },
		state: { status: "error", pending: false, error: { status: 403 }, onRetry: fn() },
	},
	play: async ({ args }) => {
		await expect(args.questions).toHaveLength(5);
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("You do not have access to this page")).toBeVisible();
		await expect(panel.queryByText(new RegExp(packaging.name, "u"))).toBeNull();
		await expect(panel.queryByText(packaging.summary)).toBeNull();
		await expect(panel.queryByText(/archived/iu)).toBeNull();
		await expect(panel.queryByText("5 questions")).toBeNull();
		await expect(panel.queryByRole("list", { name: "Questions by status" })).toBeNull();
	},
});

/** A read that runs shows nothing of an earlier read, which can be of another workspace. */
export const ARunningReadShowsNothingOfTheEntry = meta.story({
	args: { state: { status: "loading" } },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await waitFor(async () =>
			expect(panel.getByRole("status")).toHaveTextContent("Loading this page"),
		);
		await expect(panel.queryByText(packaging.summary)).toBeNull();
		await expect(panel.queryByText(new RegExp(packaging.name, "u"))).toBeNull();
	},
});

/** After Retry loads the level, focus goes to its first heading and does not fall to the page. */
export const FocusAfterRetry = meta.story({
	render: (args) => (
		<Stateful initial={false}>
			{(loaded, setLoaded) => (
				<InLevelStack entry={{ kind: "learning", id: packaging.key }} path={args.path}>
					{(level) => (
						<LearningEntryLevel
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
			expect(panel.getByRole("heading", { name: "Learning outcomes" })).toHaveFocus(),
		);
	},
});

/** An address that names nothing in this workspace. It shows no counts, also when the page holds questions. */
export const Missing = meta.story({
	args: { entry: undefined, findings: noFindings },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(screen.getByText("We could not find this")).toBeVisible();
		await expect(panel.queryByRole("list", { name: "Questions by status" })).toBeNull();
	},
});

/** A summary of many lines scrolls with the questions, so the last question stays in reach. */
export const LongSummaryOnAPhone = meta.story({
	args: {
		entry: {
			...packaging,
			summary: Array.from(
				{ length: 14 },
				() => "Hand over a change that a reviewer can read, place and decide on.",
			).join(" "),
		},
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		const drawer = await settledDrawerPanel();
		const last = within(drawer).getByRole("button", { name: /each commit subject/u });
		last.scrollIntoView({ block: "center" });
		const { top, bottom } = last.getBoundingClientRect();
		await expect(top).toBeGreaterThanOrEqual(0);
		await expect(bottom).toBeLessThanOrEqual(window.innerHeight);
		await expect(last).toBeVisible();
	},
});

export const OnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPanelOverflow(await settledDrawerPanel());
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
