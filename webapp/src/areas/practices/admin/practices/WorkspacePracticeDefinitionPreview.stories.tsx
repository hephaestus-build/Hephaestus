import { expect, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { mockDefinitionOptions, mockScan } from "@/areas/practices/admin/practice-editor/fixtures";
import { definitionOf } from "@/mocks/fixtures/practice";
import {
	realPracticeDefinition,
	realPracticeKind,
	realPracticeSlug,
} from "@/mocks/fixtures/practice-catalog";
import { bundledGuidance, bundledPractice } from "@/stories/practice-guidance-story-mock-data";
import { expectNoOverflowingElement } from "@/stories/reflow";
import { precedes } from "@/test/dom";

import { handOffWorkflow } from "@/areas/practices/admin/catalog/fixtures";
import { practiceScript } from "./fixtures";
import { WorkspacePracticeDefinitionPreview } from "./WorkspacePracticeDefinitionPreview";

const definition = definitionOf({
	name: "Describe what changed and why",
	criteria: "Confirm the pull request explains both the change and its motivation.",
	script: practiceScript(),
});

const definitionWithQuestions = {
	...definition,
	script: null,
	questions: [
		{ key: "names-goal", text: "Does the description name the goal of the change?" },
		{ key: "names-check", text: "Does the description say how the change was checked?" },
	],
};

const meta = preview.meta({
	component: WorkspacePracticeDefinitionPreview,
	parameters: { layout: "padded", chromatic: { viewports: [320, 1440] } },
	// A real bundled practice, not invented copy: the layout claims below are about its size.
	args: {
		slug: realPracticeSlug,
		kind: realPracticeKind,
		definition: realPracticeDefinition,
		options: mockDefinitionOptions,
	},
});

export const Complete = meta.story({
	args: { kind: "scm.pull_request", definition, version: 4 },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Hephaestus does not run this practice")).toBeNull();
		const settings = canvas.getByRole("region", { name: "Review settings" });
		const row = (label: string) => within(settings).getByText(label).nextElementSibling;
		await expect(row("Review on")).toHaveTextContent(/Opened.*Marked ready for review/u);
		await expect(row("Review on")).toHaveTextContent(/Draft status: Ready for review/u);
		await expect(row("About")).toHaveTextContent("Author");
		await expect(row("Reviewed by")).toHaveTextContent("Hephaestus");
		await expect(row("Reads")).toHaveTextContent("Pull request details (required)");
		await expect(row("Script")).toHaveTextContent("Practice script");
		await expect(row("Repository reviews")).toHaveTextContent("Not used in repository reviews");
		await expect(row("Version")).toHaveTextContent("Version 4");
		await expect(canvas.queryByText(/definePracticeScript/u)).not.toBeInTheDocument();
		// What a screen reader announces: a collapsed button in an `h3`, in Safari's Tab order.
		const decides = canvas.getByRole("button", { name: "How it decides" });
		const scriptFold = canvas.getByRole("button", { name: "Practice script" });
		for (const fold of [decides, scriptFold]) {
			await expect(fold.closest("h3")).not.toBeNull();
			await expect(fold).toHaveAttribute("aria-expanded", "false");
			await expect(fold).toHaveAttribute("tabindex", "0");
		}
		await userEvent.click(scriptFold);
		await expect(scriptFold).toHaveAttribute("aria-expanded", "true");
		// Each source line is separate; both the import and the call name the helper.
		await waitFor(async () => {
			await expect(canvas.getAllByText(/definePracticeScript/u)[0]).toBeVisible();
		});
		await expect(canvas.getByRole("button", { name: "Copy practice script" })).toBeEnabled();
		await expect(precedes(settings, decides)).toBe(true);
	},
});

/** A migrated practice bound to an event of another kind of work: Hephaestus never selects it. */
export const NotRunnable = meta.story({
	args: {
		kind: "scm.pull_request",
		definition: definitionOf({
			reviewOn: { events: ["scm.pull_request_review.submitted"], state: {} },
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hephaestus does not run this practice")).toBeVisible();
		await expect(
			canvas.getByText(/Pull request review submitted, which this kind of work does not offer/u),
		).toBeVisible();
	},
});

export const StandardWorkflow = meta.story({
	args: {
		kind: "scm.pull_request",
		definition: { ...definition, script: null },
		workflowPackage: null,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Standard")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Practice script" })).not.toBeInTheDocument();
	},
});

export const UsedInRepositoryReviews = meta.story({
	args: { kind: "scm.pull_request", definition: { ...definition, scan: mockScan } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Include: **/*.ts, **/*.tsx")).toBeVisible();
		await expect(canvas.getByText("Exclude: **/*.gen.ts")).toBeVisible();
		await expect(
			canvas.queryByText(/Item kind:|Read contract:|scm\.repository\.tree/u),
		).not.toBeInTheDocument();
	},
});

export const NotForRepositoryReviews = meta.story({
	args: { kind: "scm.issue", definition: definitionOf({ reviewOn: { events: [], state: {} } }) },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Repository reviews do not cover this kind of work"),
		).toBeVisible();
		await expect(canvas.getByText("Only when someone asks")).toBeVisible();
	},
});

export const AboutTheRepository = meta.story({
	args: {
		kind: "scm.repository",
		definition: definitionOf({ reviewOn: { events: [], state: {} } }),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Judges the repository itself")).toBeVisible();
	},
});

export const ReviewedByPeople = meta.story({
	args: {
		kind: "scm.pull_request",
		definition: definitionOf({
			reviewedBy: {
				by: "PEOPLE",
				humanReason: { code: "DESIGN_JUDGEMENT", description: "Design choices need a person." },
				limits: [],
			},
			reads: { contract: "3.0.0", sources: [] },
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("People")).toBeVisible();
		await expect(canvas.getByText("Design choices need a person.")).toBeVisible();
	},
});

export const ReviewedByNobody = meta.story({
	args: {
		kind: "scm.pull_request",
		definition: definitionOf({
			reviewedBy: { by: "NOBODY", humanReason: null, limits: [] },
			reads: { contract: "3.0.0", sources: [] },
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Nobody")).toBeVisible();
		await expect(
			canvas.getByText("This practice offers guidance without automated review."),
		).toBeVisible();
	},
});

export const ScopedMerger = meta.story({
	args: {
		kind: "scm.pull_request",
		definition: definitionOf({
			about: "MERGER",
			appliesWhen: {
				otherwise: "The change has no Swift code.",
				anyOf: [{ changedPath: ["**/*.swift"] }],
			},
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Whoever merged it")).toBeVisible();
		await expect(canvas.getByText("Changes a path matching **/*.swift")).toBeVisible();
		await expect(canvas.getByText("Otherwise: The change has no Swift code.")).toBeVisible();
	},
});

export const AboutTheWork = meta.story({
	args: { kind: "scm.pull_request", definition: definitionOf({ about: null }) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The work")).toBeVisible();
	},
});

export const LongContentInDarkMode = meta.story({
	args: {
		kind: "scm.pull_request",
		definition: {
			...definition,
			criteria:
				"Confirm that the pull request explains the behavior change, the operational constraints that shaped it, the alternatives considered, and the evidence used to verify the result. Stay silent when the change is generated automatically and no meaningful author decision exists.",
			guidance: {
				...definition.guidance,
				whatGoodLooksLike:
					"The description connects the implementation to the user-visible outcome, names the rejected alternatives without reproducing the entire design discussion, and gives reviewers concrete verification steps.",
			},
		},
	},
	globals: { theme: "dark" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/connects the implementation/u)).toBeVisible();
	},
});

/**
 * Every bundled practice writes `criteria` as markdown, and the editor promises it is supported.
 * Rendered as one paragraph it reached the reader as literal `##` and `-` characters.
 */
export const CriteriaIsMarkdown = meta.story({
	args: {
		kind: "scm.pull_request",
		definition: {
			...definition,
			script: null,
			criteria: [
				"## The standard",
				"Judge whether the change is packaged at a size a reviewer can read *end to end*.",
				"",
				"## What to look for",
				"- One self-contained concern",
				"- A `diff` a reviewer can hold in their head",
			].join("\n"),
		},
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "How it decides" }));
		const standard = await canvas.findByRole("heading", { name: "The standard", level: 4 });
		await expect(standard).toBeVisible();
		await expect(canvas.getByText("end to end").tagName).toBe("EM");
		await expect(canvas.queryByText(/^## /u)).not.toBeInTheDocument();
	},
});

/** A practice with questions shows them with its criteria, in the order in which Hephaestus asks them. */
export const WithQuestions = meta.story({
	args: {
		kind: "scm.pull_request",
		definition: definitionWithQuestions,
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("list", { name: "Questions" })).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "How it decides" }));
		const questions = await canvas.findByRole("list", { name: "Questions" });
		await expect(
			within(questions)
				.getAllByRole("listitem")
				.map((question) => question.textContent),
		).toEqual([
			"Does the description name the goal of the change?",
			"Does the description say how the change was checked?",
		]);
		await expect(
			canvas.getByText(/The first answer that is not yes decides the outcome/u),
		).toBeVisible();
	},
});

/** A stopped practice keeps its questions, and the text does not say that Hephaestus asks them now. */
export const QuestionsOfAStoppedPractice = meta.story({
	args: {
		kind: "scm.pull_request",
		definition: {
			...definitionWithQuestions,
			reviewedBy: { by: "NOBODY", humanReason: null, limits: [] },
		},
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "How it decides" }));
		await expect(
			await canvas.findByText(
				"Hephaestus asks these questions only while it reviews this practice.",
			),
		).toBeVisible();
		await expect(canvas.queryByText(/decides the outcome/u)).not.toBeInTheDocument();
	},
});

// Adoption needs the rationale first; model instructions belong behind the criteria disclosure.
export const RationaleLeadsTheCriteriaFollow = meta.story({
	play: async ({ canvas }) => {
		const rationale = canvas.getByText(realPracticeDefinition.guidance.whyItMatters);
		await expect(rationale).toBeVisible();
		await expect(
			canvas.queryByRole("heading", { name: "The standard", level: 4 }),
		).not.toBeInTheDocument();
		const criteria = canvas.getByRole("button", { name: "How it decides" });
		await expect(precedes(rationale, criteria)).toBe(true);
	},
});

export const RationaleOnly = meta.story({
	args: {
		definition: {
			...realPracticeDefinition,
			guidance: { ...realPracticeDefinition.guidance, whatGoodLooksLike: null },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(realPracticeDefinition.guidance.whyItMatters)).toBeVisible();
		await expect(
			canvas.queryByRole("heading", { name: "What good looks like" }),
		).not.toBeInTheDocument();
	},
});

export const UnknownItemKind = meta.story({
	args: { options: { ...mockDefinitionOptions, itemTypes: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("docs.document.core (required in full)")).toBeVisible();
	},
});

export const NarrowViewport = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvasElement }) => {
		await expectNoOverflowingElement(canvasElement);
	},
});

/**
 * With a visual, what good looks like captions the picture instead of standing under a heading,
 * exactly as the developer's practice level shows it. The guide follows in full under its label, so
 * the admin reads all that developers will.
 */
export const WithVisualAndGuide = meta.story({
	args: {
		kind: "scm.pull_request",
		definition: {
			...definition,
			guidance: {
				...definition.guidance,
				...bundledPractice,
				visual: bundledGuidance.visual,
				guide: bundledGuidance.guide,
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("figure", { name: bundledPractice.whatGoodLooksLike }),
		).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: "What good looks like" })).toBeNull();
		const guide = canvas.getByRole("region", { name: "Guide" });
		await expect(
			within(guide).getByRole("heading", { level: 4, name: "How to do it" }),
		).toBeVisible();
		await expect(precedes(guide, canvas.getByRole("region", { name: "Review settings" }))).toBe(
			true,
		);
	},
});

/**
 * Under a record sheet's `h3` section (the admin's practice sheet), every label and fold steps down
 * one level, so the outline skips none; Practice setup and the catalog keep the levels above.
 */
export const UnderASheetSection = meta.story({
	args: {
		...WithVisualAndGuide.input.args,
		headingLevel: 4,
		definition: {
			...definition,
			script: null,
			criteria: CriteriaIsMarkdown.input.args.definition.criteria,
			guidance: { ...definition.guidance, ...bundledPractice, guide: bundledGuidance.guide },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryAllByRole("heading", { level: 2 })).toHaveLength(0);
		await expect(canvas.queryAllByRole("heading", { level: 3 })).toHaveLength(0);
		canvas.getByRole("heading", { level: 4, name: "What good looks like" });
		const guide = canvas.getByRole("region", { name: "Guide" });
		within(guide).getByRole("heading", { level: 4, name: "Guide" });
		within(guide).getByRole("heading", { level: 5, name: "How to do it" });
		await userEvent.click(canvas.getByRole("button", { name: "How it decides" }));
		canvas.getByRole("heading", { level: 4, name: "How it decides" });
		await expect(
			await canvas.findByRole("heading", { name: "The standard", level: 5 }),
		).toBeVisible();
	},
});

export const WorkflowPackage = meta.story({
	args: { definition: { ...definition, script: null }, workflowPackage: handOffWorkflow },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/Issue handoff · Read the description → Check the issue link/u),
		).toBeVisible();
		await expect(canvas.queryByText("Built-in")).toBeNull();
	},
});

export const WorkflowNotSupplied = meta.story({
	args: { kind: "scm.pull_request", definition: { ...definition, script: null } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Standard")).toBeNull();
	},
});
