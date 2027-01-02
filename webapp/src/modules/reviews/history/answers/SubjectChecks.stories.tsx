import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { CheckRecord } from "@/modules/reviews/checks/CheckRecord";
import { answered, DECISION, Person, RUBRIC, subject } from "@/modules/reviews/checks/fixtures";
import { SubjectChecks } from "@/modules/reviews/checks/SubjectChecks";
import { WorkEvidenceList } from "@/modules/reviews/checks/WorkEvidenceList";
import { DisputeRecord } from "@/modules/reviews/disputes/DisputeRecord";

const WORDS =
	"Please cache this per request, not per workspace: two requests for one workspace can see different members after a role change.";

const words = (quote: string) => (
	<WorkEvidenceList
		label="Quoted: Comment"
		within="Comment"
		evidence={[
			{
				kind: "LOCATION",
				ofReviewedWork: true,
				quoteErased: false,
				partType: "comment",
				open: true,
				quote,
				url: "https://github.com/hephaestus/members/pull/12",
			},
		]}
	/>
);

const rows = (
	<>
		<CheckRecord
			question={RUBRIC.question}
			result={answered("rubric", RUBRIC.options[0])}
			action={<DisputeRecord onDispute={fn()} />}
		/>
		<CheckRecord
			question="Does the comment talk about the code and not about the person?"
			result={answered("category", { key: "code", label: "About the code", interpretation: "MET" })}
			action={<DisputeRecord onDispute={fn()} />}
		/>
	</>
);

const meta = preview.meta({
	component: SubjectChecks,
	parameters: { layout: "padded" },
	args: {
		subject: "Comment",
		distinction: "“Please cache this per request, not per workspace: two requests…”",
		responsible: { role: "Author", people: <Person name="Grace Hopper" /> },
		evidence: words(WORDS),
		children: rows,
	},
});

/** One comment: its author and its words once, and below them each question with its answer. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText(WORDS)).toHaveLength(1);
		await expect(canvas.getAllByText("Grace Hopper")).toHaveLength(1);
		await expect(canvas.getAllByRole("heading", { level: 4 })).toHaveLength(2);
		// The words stand below, so the subject does not name its place a second time.
		await expect(canvas.getAllByText("Comment")).toHaveLength(1);
		await expect(canvas.getByRole("link", { name: /^Open the work/u })).toBeVisible();
	},
});

/**
 * Two comments on one page. A screen reader hears in each heading which comment it is. The page
 * shows only "Comment", because the words stand below.
 */
export const HeadingsThatDiffer = meta.story({
	render: (args) => (
		<div className="flex flex-col gap-3">
			<SubjectChecks {...args} />
			<SubjectChecks {...args} distinction="“Fix this.”" evidence={words("Fix this.")} />
		</div>
	),
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", {
				level: 3,
				name: "Comment “Please cache this per request, not per workspace: two requests…”",
			}),
		).toBeVisible();
		await expect(
			canvas.getByRole("heading", { level: 3, name: "Comment “Fix this.”" }),
		).toBeVisible();
	},
});

/** A question about the work as a whole, on the page of that work. */
export const TheWorkAsAWhole = meta.story({
	args: {
		subject: undefined,
		distinction: undefined,
		responsible: undefined,
		evidence: undefined,
		children: (
			<CheckRecord
				question={DECISION.question}
				result={answered("decision", DECISION.options[0])}
			/>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 3, name: "The work" })).toBeVisible();
	},
});

/** In a list of Checks from several pieces of work, the subject is the work itself. */
export const TheWorkInAList = meta.story({
	args: { subject, distinction: undefined, responsible: undefined, evidence: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 3 })).toHaveTextContent(/#\d+/u);
	},
});

/** No question applies, and the review kept no words. The author is what tells the comment apart. */
export const WithoutItsWords = meta.story({
	args: {
		distinction: "by Grace Hopper",
		evidence: undefined,
		children: (
			<CheckRecord
				question={RUBRIC.question}
				result={{ status: "NOT_APPLICABLE" }}
				explanation="It asks for nothing."
			/>
		),
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 3, name: "Comment by Grace Hopper" }),
		).toBeVisible();
	},
});

export const LongWordsOnPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		subject:
			"File server/src/main/java/de/tum/cit/aet/hephaestus/workspace/WorkspaceMemberLookup.java",
		responsible: {
			role: "Co-author",
			people: (
				<>
					<Person name="Kim Lee" />
					<Person name="Alexandria Konstantinopoulou-Papadimitriou" />
				</>
			),
		},
	},
	play: async () => {
		await expectNoPageOverflow();
	},
});
