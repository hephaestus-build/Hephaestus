import { cleanup, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, assert, describe, expect, it, vi } from "vitest";

import type { EvidenceCitation, EvidencePiece } from "@/api/types.gen";

import { CitationEvidence } from "./CitationEvidence";
import { PartOnly, ReviewedItem } from "./evidence-scope";
import { EvidenceExcerpt } from "./EvidenceFrame";
import { FindingTarget, FindingTargets } from "./FindingTarget";
import { conversation, diff, discussion, feedback, header, messages, passage } from "./fixtures";
import {
	BoardEvidenceReaderContext,
	EvidenceReaderContext,
	type BoardReaderProps,
	type OwnReaderProps,
} from "./readers";
import { BoardResultEvidence, ResultEvidence, ReviewedPassages } from "./ResultEvidence";
import { RunEvidence, TrialEvidence } from "./StoredPassage";

afterEach(cleanup);

const ready = (piece: EvidencePiece) => ({ status: "ready", piece }) as const;
const piece = (value: EvidencePiece) => render(<EvidenceExcerpt state={ready(value)} />);

/** A member's own reader, which answers each read with what `answers` holds for its piece. */
function withReader(node: React.ReactNode, answer: (locator: string) => EvidencePiece) {
	function Reader({ request, children }: OwnReaderProps) {
		return children(ready(answer(request.locator.piece)));
	}
	return render(
		<EvidenceReaderContext value={{ workspaceSlug: "acme", reader: "ada", Reader }}>
			{node}
		</EvidenceReaderContext>,
	);
}

const citation: EvidenceCitation = {
	sourceKind: "scm.pull-request.diff",
	sourcePath: null,
	path: "src/overnight.ts",
	startLine: 3,
	endLine: 4,
	quote: "return arrival <= departure;\n",
	commit: "c86e43937220ed42281582a92f2ea31f56644138",
	side: "OLD",
	piece: null,
	hidden: null,
	verification: null,
};

/** The same message ids as the page holds them: under their conversation. */
const onPage = messages.turns.map((turn) => ({
	...turn,
	message: { ...turn.message, id: `${messages.source.id}/${turn.message.id}` },
}));

describe("one released piece of evidence", () => {
	it("says that it is not available, and keeps the finding beside it", () => {
		render(<EvidenceExcerpt state={ready({ kind: "UNAVAILABLE" })}>The finding.</EvidenceExcerpt>);
		screen.getByText("This evidence isn’t available.");
		screen.getByText("The finding.");
	});

	it("reads again on Retry after a failed read, and says that it is loading before", async () => {
		const onRetry = vi.fn();
		const view = render(<EvidenceExcerpt state={{ status: "loading" }} />);
		screen.getByRole("status");
		view.unmount();
		render(
			<EvidenceExcerpt
				state={{ status: "error", error: { status: 500 }, pending: false, onRetry }}
			/>,
		);
		screen.getByText("Couldn’t load this evidence");
		await userEvent.click(screen.getByRole("button", { name: /^Retry/u }));
		expect(onRetry).toHaveBeenCalledOnce();
	});

	it("shows a changed line with its comment, the change that was suggested and the discussion", async () => {
		piece({ ...diff, thread: { ...conversation, source: diff.source } });
		await screen.findByText("Suggested change");
		await userEvent.click(screen.getByRole("button", { name: "Show discussion" }));
		await screen.findByText(/those times can match/u);
		screen.getByText("Only nearby comments from the reviewed discussion appear here.");
	});

	it("shows a cited message alone, with its context on demand", async () => {
		piece(messages);
		await screen.findByText(/I can reproduce it/u);
		screen.getByText("Cited message");
		expect(screen.queryByText(/westbound route/u)).toBeNull();
		await userEvent.click(screen.getByRole("button", { name: "Show context" }));
		screen.getByText(/westbound route/u);
		screen.getByRole("button", { name: "Hide context" });
	});

	it("does not show a cited message that was deleted", async () => {
		piece({ ...messages, turns: [], selected: 0, omissions: [] });
		await screen.findByText("This evidence isn’t available.");
	});

	it.each([
		[discussion, "Cited comment"],
		[passage, "Only the lines around this quote appear here."],
		[header, "The current state isn’t available."],
		[feedback, "This preview omits the delivery footer. The comment on the work may have changed."],
	])("says what the excerpt holds and leaves out: %#", async (value, text) => {
		piece(value);
		await screen.findByText(text);
	});

	it("leaves out an excerpt that is not of the mounted part", () => {
		const view = render(
			<PartOnly value>
				<EvidenceExcerpt state={ready(passage)} />
			</PartOnly>,
		);
		expect(view.container.textContent).toBe("");
	});

	it("points at the message on the page instead of copying it", async () => {
		const [, cited] = messages.turns;
		assert(cited);
		render(
			<ReviewedItem value={messages.source}>
				<FindingTargets>
					<FindingTarget messageTs={cited.message.id} text={cited.text} />
					<EvidenceExcerpt state={ready({ ...messages, turns: onPage })}>
						The finding.
					</EvidenceExcerpt>
				</FindingTargets>
			</ReviewedItem>,
		);
		await screen.findByRole("link", { name: "View message" });
		screen.getByText("The finding.");
	});
});

describe("the passages that a result cites", () => {
	it("says that a passage was withheld, with or without its location", () => {
		render(<CitationEvidence citations={[{ ...citation, quote: null }]} />);
		screen.getByText("Not quoted. The passage was withheld, so only its location was kept.");
		cleanup();
		render(<TrialEvidence citations={[{ source: "Discussion", path: "", quote: "" }]} />);
		screen.getByText("Not quoted. The passage was withheld.");
	});

	it("shows a stored passage with its side and its short commit, and the note after the last", () => {
		render(
			<CitationEvidence citations={[citation, { ...citation, startLine: 9, endLine: 9 }]}>
				The note.
			</CitationEvidence>,
		);
		expect(screen.getAllByRole("figure")).toHaveLength(2);
		expect(screen.getAllByText("c86e439")).toHaveLength(2);
		screen.getByText("The note.");
	});

	it("keeps the note where nothing is cited", () => {
		render(<CitationEvidence citations={[]}>The note.</CitationEvidence>);
		screen.getByText("The note.");
	});

	it("names a passage of a run by its place, what changed there and who wrote it", () => {
		render(
			<RunEvidence
				place={{
					source: "scm.pull-request.diff",
					path: "src/a.ts",
					line: 2,
					quote: "a()",
					change: "added",
				}}
				author="Ada"
			/>,
		);
		screen.getByRole("figure", { name: /a\.ts.*Added · Written by Ada/u });
	});
});

function PassageReader({ children }: BoardReaderProps) {
	return children(ready(passage));
}

const exampleRead = (resultId: string) => ({ resultId, locator: { piece: "EXAMPLE" as const } });

describe("evidence that only the developer may read", () => {
	it("reads nothing outside a workspace", () => {
		const view = render(
			<>
				<ResultEvidence resultId="r" locator={{ piece: "HEADER" }} />
				<BoardResultEvidence boardKey="b" reviewId="v" resultId="r" index={0} />
			</>,
		);
		expect(view.container.textContent).toBe("");
	});

	it.each([
		[{ piece: "CITATION" as const, index: 0 }, "Show context for citation 1"],
		[{ piece: "QUESTION" as const, index: 1 }, "Show context for question 2"],
		[{ piece: "EXAMPLE" as const }, "Show example in context"],
		[{ piece: "HEADER" as const }, "Show work details"],
		[{ piece: "COMMENT" as const }, "Show feedback text"],
	])("opens %o and says when the answer is not that", async (locator, label) => {
		withReader(<ResultEvidence resultId="r" locator={locator} />, () => ({ kind: "UNAVAILABLE" }));
		await userEvent.click(screen.getByRole("button", { name: label }));
		await screen.findByText("This evidence isn’t available.");
	});

	it("reads a board selection only as a section", async () => {
		render(
			<BoardEvidenceReaderContext
				value={{ workspaceSlug: "acme", reader: "ada", auth: () => "token", Reader: PassageReader }}
			>
				<BoardResultEvidence boardKey="b" reviewId="v" resultId="r" index={0} />
			</BoardEvidenceReaderContext>,
		);
		await userEvent.click(screen.getByRole("button", { name: "Show board selection 1" }));
		await screen.findByText("This evidence isn’t available.");
	});

	it("compares two reviewed versions only when both are of the named one", async () => {
		withReader(
			<ReviewedPassages
				item={diff.source}
				earlier={{ request: exampleRead("a"), version: "old", label: "Before" }}
				later={{ request: exampleRead("b"), version: diff.version, label: "After" }}
			/>,
			() => diff,
		);
		await userEvent.click(screen.getByRole("button", { name: "Compare reviewed passages" }));
		await screen.findByText("This evidence isn’t available.");
	});
});
