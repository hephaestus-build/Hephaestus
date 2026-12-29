import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectSettledVisible } from "@/stories/overlay";

import {
	closedPublicIssue,
	draftingReport,
	filingReport,
	savedReport,
	heldReport,
	myReports,
	privateIssue,
	publicIssue,
	securityReport,
	silentModeReport,
	stoppedReport,
	waitingForModelReport,
} from "./fixtures";
import { MyProductFeedbackList } from "./MyProductFeedbackList";

const meta = preview.meta({
	component: MyProductFeedbackList,
	args: {
		state: { status: "ready", reports: myReports },
		pending: {},
		onKeepPrivate: fn(),
		onEdit: fn(async () => true),
		onMakePrivate: fn(),
		onAllowPublicChange: fn(),
	},
});

export const Default = meta.story();

export const Loading = meta.story({
	args: { state: { status: "loading" } },
});

export const Empty = meta.story({
	args: { state: { status: "ready", reports: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No reports yet")).toBeVisible();
		await expect(canvas.getByText(/choose Send feedback in your account menu/u)).toBeVisible();
	},
});

export const LoadError = meta.story({
	args: {
		state: {
			pending: false,
			status: "error",
			error: new TypeError("Failed to fetch"),
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load your reports")).toBeVisible();
	},
});

/** A held report is drafted: it names the time it files and offers both reverses until then. */
export const Held = meta.story({
	args: { state: { status: "ready", reports: [heldReport] } },
	play: async ({ canvas, args }) => {
		await expect(canvas.getByText("Public soon")).toBeVisible();
		await expect(canvas.getByText("Private for now")).toBeVisible();
		await expect(
			canvas.getByText(
				/becomes a public issue at about \d{1,2}:\d{2} [ap]m \(in about 4 minutes\) unless you keep it private or edit it/u,
			),
		).toBeVisible();
		await expect(canvas.getByText("Removed: 1 email address")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Keep private" }));
		await expect(args.onKeepPrivate).toHaveBeenCalledWith(heldReport);
	},
});

/**
 * A drafting report says since when and the time by which it goes on without a draft, so it never
 * reads as stuck. A public one also names the end of its hold and offers Keep private meanwhile.
 */
export const Drafting = meta.story({
	args: { state: { status: "ready", reports: [draftingReport] } },
	play: async ({ canvas, args }) => {
		await expect(canvas.getByText("Drafting")).toBeVisible();
		await expect(canvas.getByText("Private for now")).toBeVisible();
		await expect(canvas.getByText(/An AI model is drafting the issue\. Started/u)).toBeVisible();
		await expect(canvas.getByText(/If the draft is not ready by about/u)).toHaveTextContent(
			/your report goes on as written and does not become public\.$/u,
		);
		await expect(
			canvas.getByText(
				/^Once drafted, it can become a public issue at about \d{1,2}:\d{2} [ap]m unless you keep it private\.$/u,
			),
		).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Edit" })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Keep private" }));
		await expect(args.onKeepPrivate).toHaveBeenCalledWith(draftingReport);
	},
});

/** The model is busy with other work: the report says so, and still names when it goes on. */
export const WaitingForModel = meta.story({
	args: { state: { status: "ready", reports: [waitingForModelReport] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Drafting")).toBeVisible();
		await expect(canvas.getByText("Private")).toBeVisible();
		await expect(
			canvas.getByText(
				/The AI model is busy with other work, so the draft waits for it\. Started/u,
			),
		).toBeVisible();
		await expect(canvas.getByText(/If the draft is not ready by about/u)).toHaveTextContent(
			/your report goes on as written\.$/u,
		);
		await expect(canvas.queryByText(/public/u)).toBeNull();
	},
});

/** Filing is out of the person's hands: no change is offered while it reaches GitHub. */
export const Filing = meta.story({
	args: { state: { status: "ready", reports: [filingReport] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Updating GitHub")).toBeVisible();
		await expect(canvas.getByText("Private for now")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /private|Edit/u })).toBeNull();
		await expect(canvas.queryByRole("switch")).toBeNull();
	},
});

/** A move ran out of attempts. The reporter can ask again without following a stale link. */
export const UnconfirmedMove = meta.story({
	args: {
		state: {
			status: "ready",
			reports: [{ ...publicIssue, state: "STOPPED", visibility: "UNKNOWN", canMakePrivate: true }],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Visibility unknown")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Make private" })).toBeEnabled();
		await expect(canvas.queryByRole("link", { name: /issue #/u })).toBeNull();
	},
});

/** Silent mode keeps the report from GitHub, and the report says so instead of looking stuck. */
export const WaitingForSilentMode = meta.story({
	args: { state: { status: "ready", reports: [silentModeReport] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Updating GitHub")).toBeVisible();
		await expect(canvas.getByText("Private for now")).toBeVisible();
		await expect(canvas.queryByText("Visibility unknown")).toBeNull();
		await expect(canvas.getByText(/Silent mode is on, so nothing goes to GitHub/u)).toBeVisible();
	},
});

/** Make private asks first: copies made while the issue was public can remain. */
export const PublicIssue = meta.story({
	args: { state: { status: "ready", reports: [publicIssue, closedPublicIssue] } },
	play: async ({ canvas, args }) => {
		await expect(canvas.getByRole("link", { name: /public issue #1234/u })).toHaveAttribute(
			"href",
			publicIssue.issueUrl,
		);
		await expect(canvas.getAllByText("Public")).toHaveLength(2);
		await expect(canvas.getAllByText(/Filed as/u, { selector: "p" })).toHaveLength(2);
		await expect(canvas.getByText(/Closed as done/u)).toBeVisible();
		const [first] = canvas.getAllByRole("button", { name: "Make private" });
		await expect(first).toHaveAccessibleDescription(publicIssue.message);
		if (first !== undefined) {
			await userEvent.click(first);
		}
		const dialog = within(await screen.findByRole("alertdialog"));
		await expectSettledVisible(
			dialog.getByText(
				"Move this issue to the private repository? It disappears from public view. Copies made while it was public can remain.",
			),
		);
		await userEvent.click(dialog.getByRole("button", { name: "Make private" }));
		await expect(args.onMakePrivate).toHaveBeenCalledWith(publicIssue);
		await waitFor(async () => expect(screen.queryByRole("alertdialog")).toBeNull());
	},
});

export const MakingPrivate = meta.story({
	args: {
		state: { status: "ready", reports: [publicIssue] },
		pending: { [publicIssue.id]: "make-private" },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Making private…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/**
 * A private issue says why in words, and Allow a public issue lets the maintainers publish it. The page
 * explains the switch once, above the reports, with the way to the default.
 */
export const PrivateIssue = meta.story({
	args: { state: { status: "ready", reports: [privateIssue, securityReport] } },
	play: async ({ canvas, args }) => {
		await expect(canvas.getAllByText("Private")).toHaveLength(2);
		await expect(canvas.getAllByText(/Filed as a private issue/u)).toHaveLength(2);
		await expect(canvas.getByText("It is not marked public, so it stays private.")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "your settings" })).toHaveAttribute(
			"href",
			"/settings/privacy#product-feedback",
		);
		await expect(
			canvas.getByRole("switch", { name: "Allow a public issue" }),
		).toHaveAccessibleDescription(
			`${privateIssue.message} Hephaestus maintainers can publish this report as a public GitHub issue. Turning this on also selects public issues by default for new reports. Turning it off affects only this report.`,
		);
		// A check kept the second one private, so it has no Allow a public issue.
		await expect(canvas.getAllByRole("switch", { name: "Allow a public issue" })).toHaveLength(1);
		await userEvent.click(canvas.getByRole("switch", { name: "Allow a public issue" }));
		await expect(args.onAllowPublicChange).toHaveBeenCalledWith(privateIssue, true);
	},
});

/** Allowed public: the switch is on, and turning it off is the way back. */
export const PublicAllowed = meta.story({
	args: {
		state: { status: "ready", reports: [{ ...privateIssue, allowPublic: true }] },
	},
	play: async ({ canvas, args }) => {
		const allow = canvas.getByRole("switch", { name: "Allow a public issue" });
		await expect(allow).toBeChecked();
		// It stays private until the maintainers publish it, and the reason recorded at filing no longer holds.
		await expect(canvas.getByText("Private")).toBeVisible();
		await expect(
			canvas.getByText("It stays private unless a maintainer publishes it."),
		).toBeVisible();
		await expect(canvas.queryByText(/not marked public/u)).not.toBeInTheDocument();
		await userEvent.click(allow);
		await expect(args.onAllowPublicChange).toHaveBeenCalledWith(
			{ ...privateIssue, allowPublic: true },
			false,
		);
	},
});

export const NotOnGitHub = meta.story({
	args: { state: { status: "ready", reports: [stoppedReport, savedReport] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Needs attention")).toBeVisible();
		await expect(
			canvas.getByText(
				"Your report is saved on this instance for its admins. They can move it to GitHub as a private issue.",
			),
		).toBeVisible();
		// Neither row has a change left to offer: the admins hold both.
		await expect(canvas.queryByRole("button", { name: /private|Edit/u })).toBeNull();
		await expect(canvas.queryByRole("switch")).toBeNull();
		await expect(canvas.queryByRole("link", { name: "your settings" })).toBeNull();
	},
});

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
});

/** A private issue copy is readable here without a private repository link. */
export const PrivateFiledCopy = meta.story({
	args: {
		state: {
			status: "ready",
			reports: [
				{
					...privateIssue,
					message: "The summary repeats the same point. ".repeat(8),
					issueTitle: "Avoid repeated points in the review summary",
					issueText:
						"### User problem\n\nThe summary repeats the same point on a long pull request.",
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("The summary repeats the same point. ".repeat(8).trim()),
		).toBeVisible();
		await expect(canvas.queryByRole("link", { name: /issue #/u })).not.toBeInTheDocument();
		await userEvent.click(
			canvas.getByRole("button", {
				name: "The issue as filed: Avoid repeated points in the review summary",
			}),
		);
		await expectSettledVisible(
			await canvas.findByText("Avoid repeated points in the review summary"),
		);
		await expect(
			await canvas.findByText("The summary repeats the same point on a long pull request."),
		).toBeVisible();
	},
});
