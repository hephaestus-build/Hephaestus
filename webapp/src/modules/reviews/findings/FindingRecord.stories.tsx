import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import {
	commentEvidence,
	DECISION,
	descriptionEvidence,
	Person,
	RUBRIC,
} from "@/modules/reviews/checks/fixtures";
import { FindingRecord } from "./FindingRecord";

const meta = preview.meta({
	component: FindingRecord,
	parameters: { layout: "padded" },
	args: {
		kind: "POSITIVE",
		claim: "Your comment on the cache names the change and the reason for it.",
		basis: "the practice Clear review comments",
		answers: [{ question: RUBRIC.question, answer: "Clear" }],
		evidence: commentEvidence,
	},
});

/** What it is, where the work shows it, and which answer it explains. The words need no click. */
export const Strength = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Strength")).toBeVisible();
		await expect(canvas.getByText(/Please cache this per request/u)).toBeVisible();
		await expect(canvas.getByText(/^Explains the answer “Clear” to/u)).toHaveTextContent(
			`Explains the answer “Clear” to ${RUBRIC.question}`,
		);
		await expect(canvas.getByText("Based on the practice Clear review comments.")).toBeVisible();
	},
});

export const Problem = meta.story({
	args: {
		kind: "NEGATIVE",
		severity: "MINOR",
		claim: "The description names no issue.",
		explanation: "A reader of the history cannot find why the change was made.",
		basis: "the practice Linked work",
		learning: "the practice Small changes",
		answers: [{ question: DECISION.question, answer: "Not met", href: "#the-description" }],
		evidence: descriptionEvidence,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Minor")).toBeVisible();
		await expect(canvas.getByText("Problem")).toBeVisible();
		await expect(canvas.getByText(/No issue yet/u)).toBeVisible();
		// The question leads to the Check, where the page has it in sight.
		await expect(canvas.getByRole("link", { name: DECISION.question })).toHaveAttribute(
			"href",
			"#the-description",
		);
		await expect(canvas.getByText(/^Based on the practice Linked work\./u)).toHaveTextContent(
			"Based on the practice Linked work. Learn more in the practice Small changes.",
		);
	},
});

/** Whose part of the work it is about, where its Checks name the same people. */
export const WithTheResponsiblePerson = meta.story({
	args: { responsible: { role: "Author", people: <Person name="Kim Lee" /> } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Author:")).toBeVisible();
		await expect(canvas.getByText("Kim Lee")).toBeVisible();
	},
});

/** A later version of the work no longer shows the problem. */
export const Resolved = meta.story({
	args: {
		kind: "NEGATIVE",
		severity: "MINOR",
		state: "RESOLVED",
		claim: "The description names no issue.",
		basis: "the practice Linked work",
		evidence: descriptionEvidence,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Resolved")).toBeVisible();
		await expect(
			canvas.getByText("A later version of the work no longer shows this."),
		).toBeVisible();
	},
});

/**
 * Taken back after a dispute: it stays readable and says that it no longer counts. It names no Check
 * any more, and does not say that it came from none.
 */
export const Withdrawn = meta.story({
	args: { state: "WITHDRAWN", answers: [] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Withdrawn")).toBeVisible();
		await expect(
			canvas.getByText("Hephaestus took this Finding back. It no longer counts."),
		).toBeVisible();
		await expect(canvas.queryByText(/Not from a Check|Explains/u)).not.toBeInTheDocument();
	},
});

export const NotFromACheck = meta.story({
	args: {
		kind: "NEGATIVE",
		severity: "MAJOR",
		claim: "The new cache is never cleared when a member leaves the workspace.",
		basis:
			"a requirement of the work itself: the issue asks that a removed member loses access at once",
		answers: [],
		evidence: commentEvidence,
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"Not from a Check: Hephaestus noticed this while it read the work. It counts in no standing.",
			),
		).toBeVisible();
	},
});

/** Each answer in a line of its own. One of the Checks is folded away, so it has no link. */
export const ExplainsSeveralChecks = meta.story({
	args: {
		answers: [
			{ question: RUBRIC.question, answer: "Clear", href: "#first" },
			{ question: RUBRIC.question, answer: "Partly clear", href: "#second" },
			{ question: DECISION.question, answer: "Met" },
		],
	},
	play: async ({ canvas }) => {
		const explains = canvas.getByText("Explains 3 answers:");
		await expect(within(explains.parentElement ?? explains).getAllByRole("listitem")).toHaveLength(
			3,
		);
		await expect(canvas.getAllByRole("link", { name: RUBRIC.question })).toHaveLength(2);
		await expect(canvas.queryByRole("link", { name: DECISION.question })).not.toBeInTheDocument();
	},
});

export const LongClaimOnPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		kind: "NEGATIVE",
		severity: "CRITICAL",
		claim:
			"WorkspaceMemberLookupCachingConfiguration.java keeps the members of a workspace for ten minutes after a role change, so a removed administrator can still approve a review during that time.",
		basis:
			"a requirement of the work itself: docs/contributor/workspace-context.mdx says that access is checked on every request",
		answers: [],
		evidence: commentEvidence,
	},
	play: async () => {
		await expectNoPageOverflow();
	},
});
