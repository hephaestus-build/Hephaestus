import { describe, expect, it } from "vitest";

import { reviewStep, reviewSteps } from "./review-step-fixtures";
import { firstFailedStep, type ReviewStepNode, stepTree } from "./review-steps";

interface Shape {
	id: string;
	inside: Shape[];
}

const shapeOf = (nodes: readonly ReviewStepNode[]): Shape[] =>
	nodes.map(({ step, children }) => ({ id: step.id, inside: shapeOf(children) }));

describe("stepTree", () => {
	it("puts each step inside its parent and numbers no round that its practice names", () => {
		const nodes = stepTree(reviewSteps);
		expect(nodes.map(({ step }) => step.name)).toStrictEqual(["check-change"]);
		expect(nodes[0]?.children.map(({ step, round }) => [step.name, round])).toStrictEqual([
			["read-linked-issue", undefined],
			["check-practice", undefined],
			["check-practice", undefined],
		]);
	});

	it("puts a step that a new attempt kept inside the parent that started again", () => {
		const nodes = stepTree([
			reviewStep("root/check"),
			reviewStep("root", { attempt: 1 }),
			reviewStep("root/read", { attempt: 1 }),
		]);
		expect(shapeOf(nodes)).toStrictEqual([
			{
				id: "root",
				inside: [
					{ id: "root/check", inside: [] },
					{ id: "root/read", inside: [] },
				],
			},
		]);
	});

	it("numbers the rounds of a loop only where it has another one", () => {
		const nodes = stepTree([
			reviewStep("alone[1]"),
			reviewStep("files[2]"),
			reviewStep("files[5]"),
		]);
		expect(nodes.map(({ round }) => round)).toStrictEqual([undefined, 1, 2]);
	});

	it("keeps a step whose parent the list does not hold", () => {
		expect(shapeOf(stepTree([reviewStep("gone/check")]))).toStrictEqual([
			{ id: "gone/check", inside: [] },
		]);
	});
});

it("selects the failed read if its workflow failed at the same instant", () => {
	const root = reviewStep("check", { kind: "WORKFLOW", state: "FAILED" });
	const failed = reviewStep("check/read", { kind: "READ", state: "FAILED" });
	expect(firstFailedStep([root, failed])).toBe(failed);
});
