import { describe, expect, it } from "vitest";

import { feedbackModeSetupRow } from "./feedback-mode-setup";

// Every Automatic practice has its copy off; the workspace switch varies.
const automaticAllOffRow = (defaultWorkCopyEnabled: boolean) =>
	feedbackModeSetupRow({
		onRequest: 0,
		automatic: 0,
		automaticWorkCopyOff: 3,
		off: 0,
		defaultMode: "AUTOMATIC",
		defaultModeChosen: true,
		defaultWorkCopyEnabled,
	});

describe("the setup row of the feedback mode", () => {
	it("names the feedback mode the first practices get while there are none", () => {
		const row = feedbackModeSetupRow({
			onRequest: 0,
			automatic: 0,
			automaticWorkCopyOff: 0,
			off: 0,
			defaultMode: "AUTOMATIC",
			defaultModeChosen: true,
			defaultWorkCopyEnabled: true,
		});
		expect(row.summary).toMatch(/^Automatic\. /u);
		expect(row.status).toBe("done");
	});

	it("marks the step done once a default mode is chosen, and says whether copies post on the work", () => {
		expect(automaticAllOffRow(false).status).toBe("done");
		expect(automaticAllOffRow(false).summary).toMatch(/Hephaestus posts no copies on the work\.$/u);
		// A group or practice turned the copy off for every Automatic practice, under a workspace that has it on.
		expect(automaticAllOffRow(true).summary).toMatch(/Hephaestus posts no copies on the work\.$/u);
	});

	it("says for how many Automatic practices copies post on the work", () => {
		const row = feedbackModeSetupRow({
			onRequest: 0,
			automatic: 2,
			automaticWorkCopyOff: 1,
			off: 0,
			defaultMode: "AUTOMATIC",
			defaultModeChosen: true,
			defaultWorkCopyEnabled: true,
		});
		expect(row.summary).toMatch(
			/Hephaestus posts copies on the work for 2 of 3 Automatic practices\.$/u,
		);
	});

	it("says nothing about copies on the work when no practice is Automatic", () => {
		const row = feedbackModeSetupRow({
			onRequest: 3,
			automatic: 0,
			automaticWorkCopyOff: 0,
			off: 0,
			defaultMode: "ON_REQUEST",
			defaultModeChosen: true,
			defaultWorkCopyEnabled: true,
		});
		expect(row.status).toBe("done");
		expect(row.summary).not.toMatch(/Copies on the work/u);
	});

	it("leaves the step incomplete while no default mode is chosen", () => {
		const row = feedbackModeSetupRow({
			onRequest: 0,
			automatic: 0,
			automaticWorkCopyOff: 0,
			off: 0,
			defaultMode: "AUTOMATIC",
			defaultModeChosen: false,
			defaultWorkCopyEnabled: false,
		});
		expect(row.status).toBe("incomplete");
		expect(row.summary).toMatch(/Hephaestus posts nothing on the work\.$/u);
	});

	it("counts Automatic with and without the work copy as one mode", () => {
		const row = feedbackModeSetupRow({
			onRequest: 0,
			automatic: 2,
			automaticWorkCopyOff: 1,
			off: 1,
			defaultMode: "AUTOMATIC",
			defaultModeChosen: true,
			defaultWorkCopyEnabled: true,
		});
		expect(row.summary).toBe(
			"Automatic for 3 practices and off for 1 practice. Hephaestus posts copies on the work for 2 of 3 Automatic practices.",
		);
	});

	it("marks feedback off for every practice as done, since an admin chose it", () => {
		const row = feedbackModeSetupRow({
			onRequest: 0,
			automatic: 0,
			automaticWorkCopyOff: 0,
			off: 3,
			defaultMode: "OFF",
			defaultModeChosen: true,
			defaultWorkCopyEnabled: true,
		});
		expect(row.status).toBe("done");
	});

	it("does not read a missing answer as set up", () => {
		expect(feedbackModeSetupRow(undefined).status).toBe("unknown");
	});
});
