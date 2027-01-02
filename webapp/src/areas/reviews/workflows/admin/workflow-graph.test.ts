import { expect, it } from "vitest";
import { workflowGraph } from "./workflow-graph";

it("rejects a published step with no source location", () => {
	expect(
		workflowGraph.safeParse({
			name: "Read",
			inputs: [],
			sequence: [{ id: "a", label: "Read", body: [], kind: "read" }],
		}).success,
	).toBe(false);
});

const graph = (node: object) => ({ name: "Review comments", inputs: [], sequence: [node] });

it("reads a check with its questions and who answers them, and refuses one with no question", () => {
	const check = { line: 4, id: "comments", label: "Read each comment", body: [], kind: "check" };
	const asked = { ...check, criteria: ["comment-clarity"], by: "MODEL", secondLook: true };
	expect(workflowGraph.parse(graph(asked)).sequence).toStrictEqual([asked]);
	expect(workflowGraph.safeParse(graph({ ...asked, criteria: [] })).success).toBe(false);
	expect(workflowGraph.safeParse(graph({ ...asked, by: "PERSON" })).success).toBe(false);
	expect(workflowGraph.safeParse(graph(check)).success).toBe(false);
});
