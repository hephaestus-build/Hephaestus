import { afterEach, describe, expect, it, vi } from "vitest";

import { toast } from "@/lib/toast";
import { toolChoiceTestState, warnUntestedToolChoice } from "./llm-tool-choice-test";

const ofModel = { variables: { path: { id: 7 } }, error: null };

describe("toolChoiceTestState", () => {
	it("names why a test from the button did not finish and keeps the saved result", () => {
		expect(
			toolChoiceTestState(
				7,
				{ ...ofModel, status: "success", data: { error: "BUDGET" } },
				"workspace",
			),
		).toStrictEqual({
			status: "failed",
			message:
				"The AI budget is used up, so the test wasn’t sent. The previous test result is still available.",
		});
	});

	it("names the installation budget for instance tests", () => {
		expect(
			toolChoiceTestState(
				7,
				{ ...ofModel, status: "success", data: { error: "BUDGET" } },
				"instance",
			),
		).toStrictEqual({
			status: "failed",
			message:
				"The installation budget blocked this test. Check Usage and budget. The previous test result is still available.",
		});
	});

	it("reads an answer with neither a result nor a class as inconclusive", () => {
		expect(
			toolChoiceTestState(7, { ...ofModel, status: "success", data: {} }, "workspace"),
		).toStrictEqual({
			status: "failed",
			message: "The test was inconclusive. The previous test result is still available.",
		});
	});

	it("shows a finished test as its saved result", () => {
		expect(
			toolChoiceTestState(
				7,
				{ ...ofModel, status: "success", data: { forcedToolChoice: false } },
				"workspace",
			),
		).toStrictEqual({ status: "idle" });
	});

	it("ignores a test of another model", () => {
		expect(toolChoiceTestState(8, { ...ofModel, status: "pending" }, "workspace")).toStrictEqual({
			status: "idle",
		});
	});
});

describe("warnUntestedToolChoice", () => {
	afterEach(() => {
		vi.restoreAllMocks();
	});

	it("warns that a saved model stays not tested", () => {
		const warning = vi.spyOn(toast, "warning").mockReturnValue("");
		warnUntestedToolChoice("AUTH", "instance");
		expect(warning).toHaveBeenCalledWith("Tool choice not tested", {
			description: "The provider didn’t accept the key. The model is saved but untested.",
		});
	});

	it("says nothing when the test finished or did not run", () => {
		const warning = vi.spyOn(toast, "warning").mockReturnValue("");
		warnUntestedToolChoice(undefined, "instance");
		expect(warning).not.toHaveBeenCalled();
	});
});
