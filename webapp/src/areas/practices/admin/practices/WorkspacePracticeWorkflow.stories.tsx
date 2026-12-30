import { expect, fireEvent, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { Stateful } from "@/stories/stateful";
import { workflow, draft, openPractice, sharedPractice } from "./workflow-fixtures";
import { WorkspacePracticeWorkflow } from "./WorkspacePracticeWorkflow";

const meta = preview.meta({
	component: WorkspacePracticeWorkflow,
	tags: ["autodocs"],
	args: { state: workflow },
	argTypes: { state: { control: false } },
});

export const Draft = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("checkbox", { name: openPractice.name })).toBeChecked();
		await expect(canvas.getByRole("checkbox", { name: sharedPractice.name })).not.toBeChecked();
		await userEvent.click(canvas.getByRole("button", { name: "Test workflow" }));
		await expect(draft.onTest).toHaveBeenCalledWith([openPractice.pin]);
		const publish = canvas.getByRole("button", { name: "Publish without testing" });
		await expect(publish).toBeDisabled();
		await userEvent.click(canvas.getByRole("radio", { name: "No" }));
		await userEvent.type(
			canvas.getByRole("textbox", { name: /Reason for/u }),
			"The rule may be stricter.",
		);
		await expect(publish).toBeDisabled();
		await userEvent.click(canvas.getByRole("checkbox", { name: /Publish without a test/u }));
		await userEvent.click(publish);
		await expect(draft.onPublish).toHaveBeenCalledWith(
			[{ ...openPractice.pin, expectation: "NEW", reason: "The rule may be stricter." }],
			true,
		);
	},
});
export const Empty = meta.story({
	args: { state: { ...workflow, current: null, previous: undefined, candidate: null } },
	play: async ({ canvas, userEvent }) => {
		const field = canvas.getByRole("textbox", { name: "What to look for" });
		await userEvent.clear(field);
		await userEvent.type(field, "Check the reason.");
		await userEvent.click(canvas.getByRole("button", { name: "Save draft" }));
		await expect(workflow.standard.onSave).toHaveBeenCalledWith("Check the reason.");
	},
});
export const StoppedAfterUpdate = meta.story({
	args: {
		state: {
			...workflow,
			current: {
				title: "Version 3 · Practice script",
				itemKind: "scm.pull_request",
				description: "",
				testState: "NOT_NEEDED",
				blockedReason:
					"An update could not convert this version, because its script does not load. Save new instructions or a corrected workflow package, then publish and use that version. After that, resume the practice.",
			},
			standard: { ...workflow.standard, replaces: "script" },
			candidate: null,
			previous: undefined,
		},
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Change" }));
		await expect(await canvas.findByRole("textbox", { name: "What to look for" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Import practice folder" })).toBeEnabled();
		await userEvent.click(canvas.getByRole("button", { name: "Save draft" }));
		await expect(workflow.standard.onSave).toHaveBeenCalledWith(workflow.standard.instructions);
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const LoadError = meta.story({
	args: { state: { status: "error", error: new Error("Offline"), pending: false, onRetry: fn() } },
});
export const Saving = meta.story({ args: { state: { ...workflow, pending: true } } });
export const Refused = meta.story({
	args: {
		state: {
			...workflow,
			refusal: { detail: "The workflow needs a model for the second opinion." },
		},
	},
});
const onSaveOnTop = fn();
export const Stale = meta.story({
	args: {
		state: {
			...workflow,
			refusal: {
				detail: "Alex saved version 5.",
				stale: {
					difference: "What to look for now asks for a link.",
					onRefresh: fn(),
					onSaveOnTop,
				},
			},
		},
	},
	play: async ({ canvas, userEvent }) => {
		const field = canvas.getByRole("textbox", { name: "What to look for" });
		await userEvent.type(field, " Keep examples.");
		await expect(canvas.getByRole("button", { name: "Save draft" })).toBeDisabled();
		await userEvent.click(canvas.getByRole("button", { name: "Save on the new version" }));
		await expect(onSaveOnTop).toHaveBeenCalledWith(
			`${workflow.standard.instructions} Keep examples.`,
		);
	},
});
export const Manual = meta.story({
	args: {
		state: {
			...workflow,
			standard: undefined,
			candidate: null,
			previous: undefined,
			current: {
				title: "Version 2 · Manual review",
				itemKind: "scm.pull_request",
				description: "Team leads check the demo because it needs a device.",
				testState: "NOT_NEEDED",
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("No test needed")).toBeNull();
	},
});
export const GuideOnly = meta.story({
	args: {
		state: {
			...workflow,
			standard: undefined,
			candidate: null,
			previous: undefined,
			current: {
				title: "Version 1 · Guide",
				itemKind: "scm.pull_request",
				description: "This practice has no check.",
				testState: "NOT_NEEDED",
			},
		},
	},
});
export const Tested = meta.story({
	args: {
		state: {
			...workflow,
			candidate: { ...draft, targets: [{ ...openPractice, testState: "TESTED" }] },
		},
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("radio", { name: "Yes" }));
		await userEvent.type(
			canvas.getByRole("textbox", { name: /Reason for/u }),
			"The rule is clearer.",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Publish" }));
		await expect(draft.onPublish).toHaveBeenCalledWith(
			[{ ...openPractice.pin, expectation: "SAME", reason: "The rule is clearer." }],
			false,
		);
	},
});
export const NoTestNeeded = meta.story({
	args: {
		state: {
			...workflow,
			candidate: {
				...draft,
				differences: [{ field: "Guide", before: "Say why.", after: "Explain the reason." }],
				targets: [{ ...openPractice, testState: "NOT_NEEDED", needsExpectation: false }],
			},
		},
	},
});
export const Blocked = meta.story({
	args: {
		state: {
			...workflow,
			candidate: {
				...draft,
				targets: [{ ...openPractice, blockedReason: "Choose a review model in Models." }],
			},
		},
	},
});
const onUse = fn();
export const Published = meta.story({
	args: { state: { ...workflow, candidate: { ...draft, kind: "published", onUse } } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("checkbox", { name: sharedPractice.name }));
		await expect(canvas.getByRole("button", { name: "Use this version" })).toBeDisabled();
		await userEvent.click(canvas.getByRole("checkbox", { name: /Use without a test/u }));
		await userEvent.click(canvas.getByRole("button", { name: "Use this version" }));
		await expect(onUse).toHaveBeenCalledWith([openPractice.pin, sharedPractice.pin]);
		await userEvent.click(canvas.getByRole("button", { name: /Go back to version 2/u }));
		await expect(workflow.previous.onUse).not.toHaveBeenCalled();
		await expect(canvas.getByText("Check for a short title.")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Use this version" }));
		await expect(workflow.previous.onUse).toHaveBeenCalledWith([
			{ ...openPractice.pin, versionId: "9" },
		]);
	},
});
const offer = {
	...draft,
	kind: "offer" as const,
	previewId: "offer-2",
	mixed: true,
	title: "Catalog update · Standard 2",
	suggestion: "The expectation changed.",
	onAccept: fn(),
	onDecline: fn(),
};
export const CatalogUpdate = meta.story({
	args: { state: { ...workflow, candidate: offer } },
	play: async ({ canvas, userEvent }) => {
		const use = canvas.getByRole("button", { name: "Use this version" });
		await expect(use).toBeDisabled();
		await userEvent.click(canvas.getByRole("radio", { name: "No" }));
		await userEvent.type(
			canvas.getByRole("textbox", { name: /Reason for/u }),
			"We now require a reason.",
		);
		await expect(use).toBeDisabled();
		await userEvent.click(canvas.getByRole("checkbox", { name: /Use without a test/u }));
		await userEvent.click(use);
		await expect(offer.onAccept).toHaveBeenCalledWith(
			[{ ...openPractice.pin, expectation: "NEW", reason: "We now require a reason." }],
			true,
		);
	},
});
export const Decline = meta.story({
	args: { state: { ...workflow, candidate: offer } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Decline update" }));
		await expect(offer.onDecline).toHaveBeenCalledOnce();
	},
});
export const Package = meta.story({
	globals: { theme: "dark" },
	args: {
		state: {
			...workflow,
			current: {
				...workflow.current,
				title: "Version 3 · Review notes 2",
				description: "From this workspace.",
			},
			standard: undefined,
			onCode: fn(),
			onTrace: fn(),
		},
	},
});

export const ExactOffer = meta.story({
	args: {
		state: {
			...workflow,
			candidate: {
				...offer,
				mixed: false,
				suggestion: "The same rules apply.",
				targets: [{ ...openPractice, needsExpectation: false, testState: "TESTED" }],
			},
		},
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Use this version" }));
		await expect(offer.onAccept).toHaveBeenCalledWith([openPractice.pin], false);
	},
});

export const NoSelection = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("checkbox", { name: openPractice.name }));
		await expect(canvas.getByRole("button", { name: "Test workflow" })).toBeDisabled();
		await expect(canvas.getByRole("button", { name: "Publish" })).toBeDisabled();
	},
});

const saveChoice = fn();
export const CompatibleWorkflow = meta.story({
	args: {
		state: { ...workflow, choices: [{ id: "22", title: "Review notes 2", onSave: saveChoice }] },
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Save draft with Review notes 2" }));
		await expect(saveChoice).toHaveBeenCalledOnce();
	},
});

export const SelectionChanged = meta.story({
	play: async ({ canvas, userEvent }) => {
		const confirmation = canvas.getByRole("checkbox", { name: /Publish without a test/u });
		await userEvent.click(confirmation);
		await expect(confirmation).toBeChecked();
		await userEvent.click(canvas.getByRole("checkbox", { name: sharedPractice.name }));
		await expect(confirmation).not.toBeChecked();
		await expect(confirmation).toHaveAccessibleName(/Explain the change/u);
		await expect(confirmation).not.toHaveAccessibleName(/Describe the test/u);
	},
});

const reviewDeclined = fn();
export const DeclinedUpdate = meta.story({
	args: { state: { ...workflow, onReviewDeclined: reviewDeclined } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Review declined update" }));
		await expect(reviewDeclined).toHaveBeenCalledOnce();
	},
});
export const TestFinished = meta.story({
	render: () => (
		<Stateful initial={false}>
			{(finished, setFinished) => (
				<WorkspacePracticeWorkflow
					state={{
						...workflow,
						candidate: {
							...draft,
							onTest: () => setFinished(true),
							targets: [
								{ ...openPractice, testState: finished ? "TESTED" : "NOT_TESTED" },
								sharedPractice,
							],
						},
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("checkbox", { name: sharedPractice.name }));
		await userEvent.type(canvas.getByRole("textbox", { name: /Reason for/u }), "Same rule.");
		await userEvent.click(canvas.getByRole("button", { name: "Test workflow" }));
		await expect(canvas.getByRole("button", { name: "Publish" })).toBeVisible();
		await expect(canvas.getByRole("checkbox", { name: sharedPractice.name })).toBeChecked();
		await expect(canvas.getByRole("textbox", { name: /Reason for/u })).toHaveValue("Same rule.");
	},
});
export const PreviewRefreshed = meta.story({
	render: () => (
		<Stateful initial={false}>
			{(fresh, refresh) => (
				<WorkspacePracticeWorkflow
					state={{
						...workflow,
						standard: {
							...workflow.standard,
							instructions: fresh ? "Include the issue link." : workflow.standard.instructions,
						},
						refusal: fresh
							? undefined
							: {
									detail: "Alex saved version 5.",
									stale: {
										difference: "The instructions changed.",
										onRefresh: () => refresh(true),
									},
								},
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ canvas, userEvent }) => {
		const box = canvas.getByRole("textbox", { name: "What to look for" });
		await userEvent.type(box, " My rule.");
		await userEvent.click(canvas.getByRole("button", { name: "Refresh preview" }));
		await expect(canvas.getByText("Include the issue link.")).toBeVisible();
		await expect(box).toHaveValue(`${workflow.standard.instructions} My rule.`);
		await expect(canvas.getByRole("button", { name: "Save draft" })).toBeDisabled();
		await userEvent.click(canvas.getByRole("button", { name: "Discard edits" }));
		await expect(box).toHaveValue("Include the issue link.");
	},
});
export const AfterSave = meta.story({
	render: () => (
		<Stateful initial={workflow.standard.instructions}>
			{(instructions, save) => (
				<WorkspacePracticeWorkflow
					state={{
						...workflow,
						standard: { instructions, onSave: save },
						onImport: () => save("Imported text."),
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ canvas, userEvent }) => {
		const box = canvas.getByRole("textbox", { name: "What to look for" });
		await userEvent.type(box, " My rule.");
		await userEvent.click(canvas.getByRole("button", { name: "Save draft" }));
		const file = new File(["Imported text."], "practice.md");
		Object.defineProperty(file, "webkitRelativePath", { value: "review/practice.md" });
		await userEvent.upload(canvas.getByLabelText("Practice folder"), file);
		await userEvent.click(await canvas.findByRole("button", { name: "Save draft from files" }));
		await expect(box).toHaveValue("Imported text.");
		await expect(canvas.getByRole("button", { name: "Import practice folder" })).toBeEnabled();
	},
});

export const ReturnCancelled = meta.story({
	play: async ({ canvas, userEvent }) => {
		const reason = canvas.getByRole("textbox", { name: /Reason for/u });
		await expect(reason).toHaveAccessibleDescription(
			"Do not name people, because the workspace keeps this reason even after your account is deleted.",
		);
		await userEvent.type(reason, "The same rule applies.");
		await userEvent.click(canvas.getByRole("radio", { name: "Yes" }));
		await userEvent.click(canvas.getByRole("button", { name: /Go back to version 2/u }));
		await expect(canvas.queryByRole("textbox", { name: /Reason for/u })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Cancel return" }));
		await expect(canvas.getByRole("textbox", { name: /Reason for/u })).toHaveValue(
			"The same rule applies.",
		);
		await expect(canvas.getByRole("radio", { name: "Yes" })).toBeChecked();
	},
});

export const MissingTarget = meta.story({
	args: {
		state: {
			...workflow,
			previous: { ...workflow.previous, targets: [sharedPractice] },
			candidate: { ...draft, targets: [sharedPractice] },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: /Go back/u })).toBeNull();
		await expect(canvas.getByText("This preview does not include the open practice")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /Publish/u })).toBeNull();
	},
});

export const TestStateChanged = meta.story({
	render: () => (
		<Stateful initial={false}>
			{(finished, finish) => (
				<WorkspacePracticeWorkflow
					state={{
						...workflow,
						candidate: {
							...draft,
							targets: [
								{ ...openPractice, testState: finished ? "TESTED" : "NOT_TESTED" },
								{ ...sharedPractice, testState: "NOT_TESTED" },
							],
							onTest: () => finish(true),
						},
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("checkbox", { name: sharedPractice.name }));
		await userEvent.click(canvas.getByRole("checkbox", { name: /Publish without a test/u }));
		await userEvent.click(canvas.getByRole("button", { name: "Test workflow" }));
		await expect(
			canvas.getByRole("checkbox", { name: /Publish without a test/u }),
		).not.toBeChecked();
		await expect(canvas.getByRole("checkbox", { name: sharedPractice.name })).toBeChecked();
	},
});

export const ReasonLength = meta.story({
	args: {
		state: {
			...workflow,
			candidate: { ...draft, targets: [{ ...openPractice, testState: "TESTED" }] },
		},
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("radio", { name: "Yes" }));
		const field = canvas.getByRole("textbox", { name: /Reason for/u });
		const publish = canvas.getByRole("button", { name: "Publish" });
		await fireEvent.change(field, { target: { value: "  " } });
		await expect(publish).toBeDisabled();
		const reason = "a".repeat(1000);
		await fireEvent.change(field, { target: { value: `${reason}b` } });
		await expect(canvas.getByText(/Shorten the reason/u)).toBeVisible();
		await expect(publish).toBeDisabled();
		await fireEvent.change(field, { target: { value: ` ${reason} ` } });
		await userEvent.click(publish);
		await expect(draft.onPublish).toHaveBeenCalledWith(
			[{ ...openPractice.pin, expectation: "SAME", reason }],
			false,
		);
	},
});

export const ConflictWithNewVersion = meta.story({
	render: () => (
		<Stateful initial="original">
			{(phase, refresh) => (
				<WorkspacePracticeWorkflow
					state={{
						...workflow,
						candidate: {
							...draft,
							onPublish: () => refresh("refused"),
							targets: [
								{
									...openPractice,
									pin: { ...openPractice.pin, expectedVersionId: phase === "fresh" ? "19" : "12" },
								},
							],
						},
						refusal:
							phase === "refused"
								? {
										detail: "The version changed.",
										stale: {
											difference: "A new version is in use.",
											onRefresh: () => refresh("fresh"),
										},
									}
								: undefined,
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("radio", { name: "Yes" }));
		await userEvent.type(canvas.getByRole("textbox", { name: /Reason for/u }), "Keep this reason.");
		await userEvent.click(canvas.getByRole("checkbox", { name: /Publish without a test/u }));
		await userEvent.click(canvas.getByRole("button", { name: "Publish without testing" }));
		await userEvent.click(canvas.getByRole("button", { name: "Refresh preview" }));
		await expect(canvas.getByRole("textbox", { name: /Reason for/u })).toHaveValue(
			"Keep this reason.",
		);
		await expect(canvas.getByRole("radio", { name: "Yes" })).not.toBeChecked();
		await expect(
			canvas.getByRole("checkbox", { name: /Publish without a test/u }),
		).not.toBeChecked();
		await expect(canvas.getByRole("button", { name: "Publish without testing" })).toBeDisabled();
	},
});

const saveShared = fn();
export const SharedDraft = meta.story({
	args: {
		state: {
			...workflow,
			shared: [{ practiceSlug: "test", name: sharedPractice.name, expectedVersionId: "14" }],
			choices: [{ id: "22", title: "Review notes 2", onSave: saveShared }],
		},
	},
	play: async ({ canvas, userEvent }) => {
		const choose = canvas.getByRole("checkbox", { name: "Save a draft for Describe the test" });
		await expect(choose).not.toBeChecked();
		await userEvent.click(choose);
		await userEvent.click(canvas.getByRole("button", { name: "Save draft with Review notes 2" }));
		await expect(saveShared).toHaveBeenCalledWith([
			{ practiceSlug: "test", expectedVersionId: "14" },
		]);
		await expect(canvas.getByRole("checkbox", { name: sharedPractice.name })).not.toBeChecked();
	},
});

export const CompareSelection = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("checkbox", { name: sharedPractice.name }));
		await userEvent.click(canvas.getByRole("button", { name: "Compare versions" }));
		await expect(draft.onCompare).toHaveBeenCalledWith([openPractice.pin, sharedPractice.pin]);
	},
});

export const Calibration = meta.story({
	args: {
		state: {
			...workflow,
			candidate: null,
			calibration: { title: draft.title, onTest: fn(), onCompare: fn() },
		},
	},
});
