import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { Disagreement } from "./Disagreement";
import { FindingRecord } from "./FindingRecord";
import { commentEvidence, descriptionEvidence } from "./fixtures";

const meta = preview.meta({
	component: FindingRecord,
	parameters: { layout: "padded" },
	args: {
		kind: "STRENGTH",
		claim: "Your comment on the cache names the change and the reason for it.",
		basis: "the practice Clear review comments",
		checks: 1,
		quotes: 1,
		evidence: commentEvidence,
	},
});

export const Strength = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("Strength")).toBeVisible();
		await expect(canvas.getByText(/Explains 1 Check\./u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Evidence: 1 quote" }));
		await expect(await canvas.findByText(/Please cache this per request/u)).toBeVisible();
	},
});

export const Problem = meta.story({
	args: {
		kind: "PROBLEM",
		severity: "MINOR",
		claim: "The description names no issue.",
		detail: "Link the issue that this change closes, so a reader finds why it was made.",
		basis: "the practice Linked work",
		evidence: descriptionEvidence,
		evidenceOpen: true,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Minor")).toBeVisible();
		await expect(canvas.getByText("Problem")).toBeVisible();
		await expect(canvas.getByText(/No issue yet/u)).toBeVisible();
	},
});

export const NotFromACheck = meta.story({
	args: {
		kind: "PROBLEM",
		severity: "MAJOR",
		claim: "The new cache is never cleared when a member leaves the workspace.",
		basis:
			"a requirement of the work itself: the issue asks that a removed member loses access at once",
		checks: 0,
		evidence: commentEvidence,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Not from a Check/u)).toBeVisible();
	},
});

export const ExplainsSeveralChecks = meta.story({
	args: { checks: 3, quotes: 4 },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Explains 3 Checks\./u)).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Evidence: 4 quotes" })).toBeVisible();
	},
});

export const WithADisagreement = meta.story({
	args: {
		kind: "PROBLEM",
		severity: "MINOR",
		claim: "The description names no issue.",
		basis: "the practice Linked work",
		evidence: descriptionEvidence,
		disagreement: (
			<Disagreement
				state="OPEN"
				note="The issue is linked in the side panel of the pull request."
			/>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Open")).toBeVisible();
	},
});

export const LongClaimOnPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		kind: "PROBLEM",
		severity: "CRITICAL",
		claim:
			"WorkspaceMemberLookupCachingConfiguration.java keeps the members of a workspace for ten minutes after a role change, so a removed administrator can still approve a review during that time.",
		basis:
			"a requirement of the work itself: docs/contributor/workspace-context.mdx says that access is checked on every request",
		checks: 0,
		evidence: commentEvidence,
		evidenceOpen: true,
	},
	play: async () => {
		await expectNoPageOverflow();
	},
});
