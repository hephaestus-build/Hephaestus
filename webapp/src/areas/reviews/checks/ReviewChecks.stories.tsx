import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { CheckRecord } from "./CheckRecord";
import { Disagreement } from "./Disagreement";
import { FindingRecord } from "./FindingRecord";
import { answered, commentEvidence, DECISION, descriptionEvidence, RUBRIC } from "./fixtures";
import { ReviewChecks } from "./ReviewChecks";

const checks = (
	<>
		<CheckRecord
			headingLevel={3}
			subject="Comment by Grace Hopper on MemberLookup.java, line 41"
			question={RUBRIC.question}
			result={answered("rubric", RUBRIC.options[0])}
			findings={
				<FindingRecord
					kind="STRENGTH"
					headingLevel={4}
					claim="Your comment on the cache names the change and the reason for it."
					basis="the practice Clear review comments"
					checks={1}
					quotes={1}
					evidence={commentEvidence}
				/>
			}
		/>
		<CheckRecord
			headingLevel={3}
			question={DECISION.question}
			result={answered("decision", DECISION.options[1])}
			findings={
				<FindingRecord
					kind="PROBLEM"
					severity="MINOR"
					headingLevel={4}
					claim="The description names no issue."
					basis="the practice Linked work"
					checks={1}
					quotes={1}
					evidence={descriptionEvidence}
				/>
			}
			disagreement={<Disagreement onDisagree={fn()} />}
		/>
		<CheckRecord
			headingLevel={3}
			question="Does the change update the user guide where it changes what a user sees?"
			result={{ status: "NOT_APPLICABLE" }}
			explanation="The change has no effect that a user sees."
		/>
	</>
);

const otherFindings = (
	<FindingRecord
		kind="PROBLEM"
		severity="MAJOR"
		headingLevel={3}
		claim="The new cache is never cleared when a member leaves the workspace."
		basis="a requirement of the work itself: the issue asks that a removed member loses access at once"
		checks={0}
		quotes={1}
		evidence={commentEvidence}
	/>
);

const meta = preview.meta({
	component: ReviewChecks,
	parameters: { layout: "padded" },
	args: { checkCount: 3, checks, otherFindingCount: 1, otherFindings },
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Checks", level: 2 })).toBeVisible();
		await expect(canvas.getByText("3 Checks")).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Also noticed", level: 2 })).toBeVisible();
		await expect(canvas.getByText(/Not from a Check/u)).toBeVisible();
	},
});

/**
 * What the review looked at comes before its Checks. The sentence stands in for the picture of the
 * Workflow, which another folder draws.
 */
export const WithWhatTheReviewLookedAt = meta.story({
	args: {
		picture: (
			<p className="text-sm text-muted-foreground">
				3 of 3 questions answered. 12 review threads found, 12 examined.
			</p>
		),
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getAllByRole("heading", { level: 2 }).map((heading) => heading.textContent),
		).toEqual(["What this review looked at", "Checks", "Also noticed"]);
	},
});

export const OnlyChecks = meta.story({
	args: { otherFindingCount: 0, otherFindings: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading", { name: "Also noticed" })).not.toBeInTheDocument();
	},
});

export const NoCheck = meta.story({
	args: { checkCount: 0, checks: undefined, otherFindingCount: 0 },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This review recorded no Check.")).toBeVisible();
	},
});

export const OnPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
