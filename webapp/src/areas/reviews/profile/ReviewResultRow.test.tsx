import { render, screen, within } from "@testing-library/react";
import { beforeAll, describe, expect, it, vi } from "vitest";

import type { EvidenceCitation, ResultDetail } from "@/api/types.gen";
import { loadMarkdownRenderer } from "@/components/patterns/content/UntrustedMarkdown";
import { observationFeedbackRows } from "@/stories/feedback-rows";
import { detailResult, listedResult } from "@/stories/practice-detail-story-mock-data";

import { ReviewResultRow, type ReviewResultRowProps } from "./ReviewResultRow";

const result: ResultDetail = {
	...detailResult,
	id: "00000000-0000-0000-0000-000000000001",
	practiceSlug: "explain-decisions",
	practiceName: "Explain significant decisions",
	summary: "The reason for the timeout is missing",
	outcome: "NOT_MET",
	severity: "MINOR",
	problems: [],
	feedback: [],
};

function renderOpen(props: Partial<ReviewResultRowProps> = {}) {
	return render(
		<ul>
			<li>
				<ReviewResultRow result={result} {...props} />
			</li>
		</ul>,
	);
}

const citation = (path: string): EvidenceCitation => ({
	sourceKind: "scm.pull-request.diff",
	hidden: null,
	sourcePath: "owner/repo#1",
	path,
	side: "NEW",
	commit: null,
	startLine: 1,
	endLine: 1,
	quote: "return null;",
	piece: null,
	verification: null,
});

const core = (quote: string): EvidenceCitation => ({
	...citation("inputs/context/metadata.json"),
	sourceKind: "scm.pull-request.core",
	hidden: null,
	side: null,
	quote,
});

const NO_EVIDENCE = { citations: [], openQuestions: [], search: null, inapplicability: null };

// Loaded up front, as on a page that showed Markdown before, so the Markdown renders in the same pass.
beforeAll(async () => {
	await loadMarkdownRenderer();
});

describe("ReviewResultRow", () => {
	it("keeps a diff pair that could not fold as two blocks, each with its own key", () => {
		// React reports key collisions only through console diagnostics.
		using keyWarning = vi.spyOn(console, "error").mockReturnValue(undefined);
		renderOpen({
			result: {
				...result,
				evidence: {
					...NO_EVIDENCE,
					citations: [
						{ ...citation("src/config.ts"), side: "OLD", quote: "const timeout = 30;" },
						{ ...citation("src/config.ts"), side: "NEW", quote: null },
					],
				},
			},
		});

		expect(keyWarning).not.toHaveBeenCalled();
		expect(screen.getAllByRole("figure", { name: "src/config.ts:1" })).toHaveLength(2);
		screen.getByText("const timeout = 30;");
	});

	it("quotes each problem's place under that problem, never folded into another's", () => {
		renderOpen({
			result: {
				...result,
				problems: [
					{
						id: "a",
						resultId: result.id,
						position: 0,
						key: null,
						severity: "MAJOR",
						summary: "The title says nothing",
						explanation: "It names the ticket only.",
						citations: [core('"title" : "PROJ-12"')],
						basis: null,
						nextStep: null,
					},
					{
						id: "b",
						resultId: result.id,
						position: 1,
						key: null,
						severity: "MINOR",
						summary: "The body is empty",
						explanation: "There is no description.",
						citations: [core('"body" : ""')],
						basis: null,
						nextStep: null,
					},
				],
			},
		});

		const problems = screen.getAllByRole("listitem").filter((item) => item.closest("ol") !== null);
		expect(problems).toHaveLength(2);
		expect(problems[0]?.textContent).toContain('"title" : "PROJ-12"');
		expect(problems[0]?.textContent).not.toContain('"body" : ""');
		expect(problems[1]?.textContent).toContain('"body" : ""');
		screen.getByText("Not met · 2 problems");
	});

	it("lists what could not be settled as open questions, never as a check", async () => {
		renderOpen({
			result: {
				...result,
				outcome: "COULD_NOT_DETERMINE",
				evidence: {
					...NO_EVIDENCE,
					openQuestions: [
						{
							openQuestion: "Was the move requested?",
							wouldSettleIt: "The linked issue.",
							citation: null,
						},
					],
				},
			},
		});

		screen.getByText("Open questions");
		await screen.findByText("Was the move requested?");
		screen.getByText("The linked issue.");
		expect(screen.queryByText("What was checked")).toBeNull();
	});

	it("names a met result without a summary by its practice, once", () => {
		renderOpen({ result: { ...result, outcome: "MET", summary: null } });

		expect(screen.getAllByText("Explain significant decisions")).toHaveLength(1);
		screen.getByText("Met");
	});

	it("shows a listed result's problems by summary, with no proof and no response", () => {
		renderOpen({ result: listedResult(detailResult) });

		screen.getByText("Not met · 3 problems");
		screen.getByText("The caching change hides inside the package move");
		expect(screen.queryByText("Why it was noted")).toBeNull();
		expect(screen.queryByText("Evidence")).toBeNull();
		expect(screen.queryByRole("group")).toBeNull();
	});

	it("marks a listed result incorrect only when the server names when", () => {
		// A listed result leaves out a mark it does not have; the detail read sends null.
		const listed = listedResult(result);
		const { rerender } = renderOpen({ result: { ...listed, markedIncorrectAt: undefined } });
		expect(screen.queryByText("Marked incorrect")).toBeNull();
		rerender(
			<ul>
				<li>
					<ReviewResultRow
						result={{ ...listed, markedIncorrectAt: new Date("2026-09-01T10:00:00Z") }}
					/>
				</li>
			</ul>,
		);
		expect(screen.getAllByText("Marked incorrect").length).toBeGreaterThan(0);
	});

	it("reads a currentness that this build does not know as unverified, never as current", () => {
		renderOpen({ result: { ...result, currentness: "SUPERSEDED" } });

		expect(
			screen.getAllByText(/cannot tell whether this observation is current/u).length,
		).toBeGreaterThan(0);
	});

	it("lists each piece of a result's feedback with where it went, and offers no response there", () => {
		renderOpen({
			renderFeedback: observationFeedbackRows(),
			result: {
				...detailResult,
				feedback: [
					...detailResult.feedback,
					{
						id: "00000000-0000-0000-0000-0000000001d1",
						destination: "PRACTICE_PAGE",
						state: "DELIVERED",
						deliveredAt: detailResult.recordedAt,
						response: { resolution: "ADDRESSED" },
						copies: [],
					},
				],
			},
		});

		const list = screen.getByRole("list", { name: "Feedback from this observation" });
		expect(within(list).getAllByRole("listitem")).toHaveLength(detailResult.feedback.length + 1);
		within(list).getByText("On the practice page");
		// A response already given reads as a line, not as controls.
		within(list).getByText("Your response:");
		expect(screen.queryByRole("group", { name: /^Your response to the feedback/u })).toBeNull();
	});
});
