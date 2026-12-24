import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";
import { problemType } from "@/lib/problem-detail";
import { ApplyAlertUpdate, expectAlertUpdate } from "@/stories/alert-update";

import { daysAfter, daysBefore } from "@/stories/story-clock";

import { InstanceResearchPage } from "./InstanceResearchPage";

const meta = preview.meta({
	component: InstanceResearchPage,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		program: { status: "ready", organization: "TUM AET", noticeVersion: "2026-10-04" },
		workspaces: {
			status: "ready",
			options: [
				{ id: "2", label: "Intro Course (intro-course)" },
				{ id: "3", label: "Design Lab (design-lab)" },
			],
		},
		passkey: { status: "required", available: true, pending: false, onConfirm: fn() },
		release: { pending: false, completed: 0, onRelease: fn() },
		disclosures: {
			state: { status: "unchecked" },
			onCheck: fn(),
			onRecordRemoved: fn(),
			onClose: fn(),
		},
		reservedDays: {
			state: { status: "unchecked" },
			workspaces: [{ id: "2", label: "Intro Course (intro-course)" }],
			pending: false,
			onCheck: fn(),
			onReserve: fn(),
			onNarrow: fn(),
		},
	},
});

/** The question, the duties and the form; nothing is sent without the acknowledgement. */
export const ReadyToRelease = meta.story({
	play: async ({ canvas, args }) => {
		await expect(canvas.getByText("TUM AET")).toBeVisible();
		await expect(
			canvas.getByText(/You can export each day only once per workspace/u),
		).toBeVisible();
		await expect(canvas.getByText(/pseudonymous personal data, not anonymous/u)).toBeVisible();
		// The days are required fields, so the browser stops an empty form before it is sent.
		await userEvent.click(canvas.getByRole("button", { name: "Export and download" }));
		await expect(args.release.onRelease).not.toHaveBeenCalled();
		await expect(canvas.getByRole("button", { name: "Confirm with passkey" })).toBeEnabled();
	},
});

/** Without a program nothing new can be exported, but earlier datasets stay workable. */
export const NoResearchProgram = meta.story({
	args: {
		program: { status: "ready", noticeVersion: "2026-10-04" },
		disclosures: {
			state: {
				status: "ready",
				revision: 1,
				datasets: [
					{
						datasetId: "6f1c2b8e-4d3a-4f6b-9a1e-2c7d8e9f0a1b",
						workspaceLabel: "Intro Course",
						createdAt: daysBefore(40),
						useUntil: daysAfter(300),
						useExpired: false,
						removals: [
							{
								participantKey: "p_abcdefghijklmnopqrstuvwxyz",
								reason: "QUESTION_CHANGED",
								requiredAt: daysBefore(2),
							},
						],
					},
				],
			},
			onCheck: fn(),
			onRecordRemoved: fn(),
			onClose: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This instance runs no research program")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Export and download" })).toBeNull();
		await expect(canvas.getByRole("button", { name: "Record removal…" })).toBeEnabled();
		await expect(canvas.getByRole("button", { name: "Close dataset…" })).toBeEnabled();
	},
});

export const Releasing = meta.story({
	args: { release: { pending: true, completed: 0, onRelease: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Exporting…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const Released = meta.story({
	args: {
		release: {
			pending: false,
			completed: 1,
			onRelease: fn(),
			outcome: {
				kind: "receipt",
				receipt: {
					schema: "hephaestus.research-dataset",
					schemaVersion: 3,
					datasetId: "6f1c2b8e-4d3a-4f6b-9a1e-2c7d8e9f0a1b",
					classification: "PSEUDONYMOUS_PERSONAL_DATA",
					window: { from: "2026-04-01", to: "2026-10-01" },
					useUntil: "2027-10-01",
					minimumParticipants: 50,
				},
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Dataset exported" })).toBeVisible();
		await expect(canvas.getByText(/you cannot download it again/u)).toBeVisible();
		await expect(canvas.getByText("50 or more")).toBeVisible();
	},
});

/** A failed export is not retried; the operator checks the open datasets first. */
export const ReleaseFailed = meta.story({
	args: {
		release: {
			pending: false,
			completed: 0,
			onRelease: fn(),
			error: { status: 502, title: "Bad gateway" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Check open datasets before you export again/u)).toBeVisible();
	},
});

export const ConsentChanged = meta.story({
	args: {
		release: {
			pending: false,
			completed: 0,
			onRelease: fn(),
			error: {
				status: 409,
				type: "about:blank",
				detail: "Research consent changed while the dataset was built. Nothing was released.",
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No dataset was exported")).toBeVisible();
		await expect(canvas.getByText(/Research consent changed/u)).toBeVisible();
		await expect(canvas.queryByText(/Check open datasets before you export again/u)).toBeNull();
	},
});

export const OverlappingDays = meta.story({
	args: {
		release: {
			pending: false,
			completed: 0,
			onRelease: fn(),
			error: { type: problemType("research-window-overlap"), status: 409 },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Choose other days for this workspace/u)).toBeVisible();
		await expect(canvas.queryByText(/Check open datasets before you export again/u)).toBeNull();
	},
});

/** The server refused the export because the window has too few participants. Nothing was recorded. */
export const ReleaseRefusedTooFewParticipants = meta.story({
	args: {
		release: {
			pending: false,
			completed: 0,
			onRelease: fn(),
			error: {
				type: problemType("research-too-few-participants"),
				status: 422,
				title: "We could not export the dataset",
				detail:
					"After every filter, it would have fewer than 20 participants. A research dataset needs at least 20 participants, so nothing was exported.",
				minPeople: 20,
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not export the dataset")).toBeVisible();
		await expect(canvas.getByText(/needs at least 20 participants/u)).toBeVisible();
		await expect(canvas.queryByText(/Check open datasets before you export again/u)).toBeNull();
	},
});

export const LoadingQuestion = meta.story({
	args: { program: { status: "loading" } },
});

export const NoUsablePasskey = meta.story({
	args: { passkey: { status: "required", available: false, pending: false, onConfirm: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: "Confirm with passkey" })).toBeNull();
		await expect(
			canvas.getByText(/you cannot export, check or update datasets here/u),
		).toBeVisible();
	},
});

/** A test instance that turned additional confirmation off: nothing asks for a passkey. */
export const ConfirmationNotRequired = meta.story({
	args: { passkey: { status: "notRequired" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/Extra authentication checks are disabled on this instance/u),
		).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Confirm with passkey" })).toBeNull();
		await expect(canvas.queryByText(/you cannot export, check or update datasets/u)).toBeNull();
		await expect(canvas.getByRole("button", { name: "Export and download" })).toBeEnabled();
	},
});

/** Until the server answers, the page neither asks for a passkey nor says that none is needed. */
export const LoadingPasskeyStatus = meta.story({
	args: { passkey: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/may ask for a recent passkey confirmation/u)).toBeVisible();
		await expect(canvas.queryByText(/checks are disabled/u)).toBeNull();
		await expect(canvas.queryByText(/you cannot export, check or update datasets/u)).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Confirm with passkey" })).toBeNull();
	},
});

/** A failed status read keeps the export: the server still checks the request itself. */
export const PasskeyStatusFailed = meta.story({
	args: {
		passkey: {
			pending: false,
			status: "error",
			error: { status: 503, title: "Unavailable" },
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load your passkey status")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
		await expect(canvas.queryByText(/checks are disabled/u)).toBeNull();
		await expect(canvas.queryByText(/you cannot export, check or update datasets/u)).toBeNull();
		await expect(canvas.getByRole("button", { name: "Export and download" })).toBeEnabled();
	},
});

export const NarrowScreen = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
});

export const DownloadedWithoutReceipt = meta.story({
	render: (args) => (
		<ApplyAlertUpdate>
			{(updated) => (
				<InstanceResearchPage
					{...args}
					release={updated ? { ...args.release, outcome: { kind: "downloaded" } } : args.release}
				/>
			)}
		</ApplyAlertUpdate>
	),
	play: async ({ canvas }) => {
		await expectAlertUpdate(canvas, "The file downloaded", async () =>
			userEvent.click(canvas.getByRole("button", { name: "Apply update" })),
		);
	},
});
