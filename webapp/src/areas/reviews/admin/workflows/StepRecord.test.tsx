import { cleanup, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, it } from "vitest";

import { StepRecord } from "./StepRecord";

afterEach(cleanup);

const record = (value: unknown) => render(<StepRecord value={JSON.stringify(value)} />);
const read = (query: object, receipt: object, pages?: object[]) =>
	record({
		kind: "read",
		input: query,
		output: { receipt: { query, status: "complete", ...receipt }, pages },
	});
const passage = {
	source: "change",
	path: "item/record.json",
	revision: "abc123",
	from: 4,
	to: 4,
	text: "title: Retry",
};

describe("what a step's record says", () => {
	it("says that a record it cannot read is unavailable, and shows plain text as it is", () => {
		record({ kind: "something-else" });
		screen.getByText("These details are unavailable.");
		cleanup();
		render(<StepRecord value="No changed files." />);
		screen.getByText("No changed files.");
	});

	it("says what a read did not get, instead of showing an empty result", () => {
		const view = read(
			{ op: "source", scope: "change" },
			{
				status: "unavailable",
				scanned: 1,
				omitted: [{ source: "diff", reason: "UNKNOWN_CODE" }, { reason: "INCOMPLETE" }],
			},
		);
		screen.getByRole("heading", { name: "Changed files" });
		screen.getByText("1 file");
		screen.getByText("Read status · unavailable");
		screen.getByText("diff · The reason is unavailable.");
		screen.getByText("The text of this read was not kept.");
		view.unmount();
		read({ op: "history", path: "a.ts" }, { status: "partial" }, []);
		screen.getByRole("heading", { name: "Read the history of a.ts" });
		screen.getByText("Read status · partial");
		screen.getByText("No passages recorded.");
	});

	it.each([
		[{ op: "range", path: "a.ts", from: 1, to: 3 }, "Read a.ts · Lines 1–3"],
		[{ op: "references", symbol: "retry" }, "Find uses of retry"],
		[{ op: "list", root: "src" }, "List files in src"],
		[{ op: "diff", base: "main" }, "Read changes since main"],
		[{ op: "source", scope: "wiki" }, "Read wiki"],
		[
			{ op: "search", pattern: "Retry", scope: "tests", glob: "*.ts" },
			"Search for “Retry” in *.ts",
		],
	])("names the question of the read %o", (query, name) => {
		read(query, {}, []);
		screen.getByRole("heading", { name });
	});

	it("names a pull request's details by what they are, and opens their passage", async () => {
		read({ op: "source", scope: "record" }, {}, [passage]);
		await userEvent.click(screen.getByRole("button", { name: /Pull request details · Line 4/u }));
		screen.getByText("title: Retry");
	});

	it("shows an answer without a judgment as it arrived, with each refused attempt", () => {
		record({
			kind: "agent",
			output: { note: "unfinished" },
			rejections: [{ attempt: 1, reason: "The quote is not in the file.", field: "evidence.0" }],
		});
		screen.getByText("The full record of this answer was not kept.");
		screen.getByText(/"note": "unfinished"/u);
		screen.getByRole("heading", { name: "Rejected answers" });
		screen.getByText(/Answer 1 · The quote is not in the file\./u);
		screen.getByText("evidence.0");
	});

	it("tells the turns apart: refused, a read, an answer and no usable reply", async () => {
		record({
			kind: "agent",
			output: "Plain answer",
			turns: [
				{ instructions: "Check.", rejected: { reason: "No severity.", field: "severity" } },
				{ instructions: "Read.", read: { op: "list", root: "src" } },
				{ instructions: "Judge.", answer: "Met." },
				{ instructions: "Judge again." },
			],
		});
		screen.getByText("Plain answer");
		screen.getByRole("button", { name: "Turn 2 · List files in src" });
		screen.getByRole("button", { name: "Turn 3 · Answer" });
		screen.getByRole("button", { name: "Turn 4 · No usable reply" });
		await userEvent.click(screen.getByRole("button", { name: "Turn 1 · Answer refused" }));
		screen.getByText("No severity.");
	});

	it("says when a quoted line is from no passage that the record holds", () => {
		record({
			kind: "agent",
			prompt: "Check.",
			input: { evidence: [] },
			output: {
				kind: "result",
				judgment: {
					summary: "The retry has no limit.",
					outcome: "COULD_NOT_DETERMINE",
					problems: [
						{ quotes: [{ source: "x", revision: "r", from: 1, to: 2, quote: "while (true)" }] },
					],
				},
			},
		});
		screen.getByText(/Source not in this record/u);
		screen.getByText("while (true)");
	});
});
