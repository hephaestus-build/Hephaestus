import { afterEach, describe, expect, it, vi } from "vitest";

import { toast } from "@/lib/toast";
import { toolChoiceTestState, warnUntestedToolChoice } from "./llm-tool-choice-test";

const ofModel = { variables: { path: { id: 7 } }, error: null };

describe("toolChoiceTestState", () => {
	it("names why a test from the button did not finish and keeps the saved result", () => {
		expect(
			toolChoiceTestState(7, { ...ofModel, status: "success", data: { error: "BUDGET" } }),
		).toStrictEqual({
			status: "failed",
			message: "The AI budget is used up, so the test was not sent. The previous result is kept.",
		});
	});

	it("reads an answer with neither a result nor a class as inconclusive", () => {
		expect(toolChoiceTestState(7, { ...ofModel, status: "success", data: {} })).toStrictEqual({
			status: "failed",
			message: "The test was inconclusive. The previous result is kept.",
		});
	});

	it("shows a finished test as its saved result", () => {
		expect(
			toolChoiceTestState(7, { ...ofModel, status: "success", data: { forcedToolChoice: false } }),
		).toStrictEqual({ status: "idle" });
	});

	it("ignores a test of another model", () => {
		expect(toolChoiceTestState(8, { ...ofModel, status: "pending" })).toStrictEqual({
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
		warnUntestedToolChoice("AUTH");
		expect(warning).toHaveBeenCalledWith("Tool choice not tested", {
			description: "The provider did not accept the key. The model is saved and stays not tested.",
		});
	});

	it("says nothing when the test finished or did not run", () => {
		const warning = vi.spyOn(toast, "warning").mockReturnValue("");
		warnUntestedToolChoice(undefined);
		expect(warning).not.toHaveBeenCalled();
	});
});
