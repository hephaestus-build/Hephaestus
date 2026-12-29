import { useState, type ComponentProps } from "react";
import {
	expect,
	fn,
	screen,
	waitFor,
	within,
	type userEvent as storyUserEvent,
} from "storybook/test";
import preview from "#.storybook/preview";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import type { FeedbackItem } from "@/api/types.gen";
import { formatDate, formatTime } from "@/lib/dates";
import { withStandardPage } from "@/stories/decorators";
import { expectSettledVisible } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";

import { AdminFeedbackList, FeedbackReports, type FeedbackStatusFilter } from "./AdminFeedbackList";
import {
	bugReport,
	closedPublicFeedback,
	draftingFeedback,
	filedPrivateFeedback,
	filedPublicFeedback,
	heldFeedback,
	openFeedback,
	privateAllowedFeedback,
	resolvedBugReport,
	resolvedFeedback,
	silentModeFeedback,
	waitingForModelFeedback,
} from "./fixtures";

const meta = preview.meta({
	component: AdminFeedbackList,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	args: { pendingIds: new Set<string>(), onTriage: fn(), onFile: fn() },
	argTypes: { pendingIds: { control: false } },
});

const ready = (
	items: FeedbackItem[],
	filter: "OPEN" | "IN_FLIGHT" | "ON_GITHUB" | "RESOLVED" | "ALL",
	onPageChange = fn(),
) => ({ status: "ready" as const, items, filter, page: 0, totalPages: 1, onPageChange });

async function openReports(
	canvas: Pick<typeof screen, "getAllByRole">,
	user: Pick<typeof storyUserEvent, "click">,
) {
	for (const button of canvas.getAllByRole("button", { name: /^(?:Bug|Idea|General) from /u })) {
		await user.click(button);
	}
}

export const Open = meta.story({
	args: { state: ready(openFeedback, "OPEN") },
	play: async ({ canvas, args, userEvent }) => {
		await expect(canvas.getAllByText("Bug")).toHaveLength(1);
		await expect(canvas.getAllByText("Idea")).toHaveLength(1);
		await expect(canvas.getAllByText("General")).toHaveLength(2);
		// A reporter whose account is hidden and a submission from outside any workspace still read as sentences.
		await expect(canvas.getByText("Reporter unavailable")).toBeVisible();
		await expect(canvas.getAllByText("No workspace")).toHaveLength(1);
		await expect(canvas.queryByRole("button", { name: "Mark resolved" })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: /Actions for Grace Hopper/u }));
		await userEvent.click(await screen.findByRole("menuitem", { name: "Mark resolved" }));
		await expect(args.onTriage).toHaveBeenCalledWith(bugReport, true);
	},
});

export const ReportDetails = meta.story({
	args: { state: ready([bugReport, resolvedBugReport, filedPrivateFeedback], "ALL") },
	play: async ({ canvas, userEvent }) => {
		const report = within(canvas.getByRole("article", { name: /Bug.*Grace Hopper/u }));

		await expect(report.queryByText(bugReport.pagePath)).toBeNull();
		await userEvent.click(report.getByRole("button", { name: /^(?:Bug|Idea|General) from /u }));
		await expectSettledVisible(await report.findByText(bugReport.pagePath));
		await expect(report.getByRole("button", { name: "Mark resolved" })).toHaveAccessibleDescription(
			/Grace Hopper/u,
		);
		await expect(report.getByText("Hephaestus 0.71.0")).toBeVisible();
		await expect(
			report.getByText(
				`Sent ${formatDate(bugReport.createdAt)}, ${formatTime(bugReport.createdAt)}`,
			),
		).toBeVisible();
		await expect(canvas.queryByText(resolvedBugReport.pagePath)).toBeNull();
	},
});

/**
 * Hephaestus is still working, so an admin has nothing to press. The report says what the reporter
 * sees: that the report can become public, and when.
 */
export const OnItsWay = meta.story({
	args: { state: ready([draftingFeedback], "IN_FLIGHT") },
	play: async ({ canvas, userEvent }) => {
		await openReports(canvas, userEvent);
		await expect(canvas.getByText("Drafting")).toBeVisible();
		await expect(canvas.getByText("Private for now")).toBeVisible();
		await expect(canvas.getByText(/An AI model is drafting the issue\. Started/u)).toBeVisible();
		await expect(canvas.getByText(/If the draft is not ready by about/u)).toHaveTextContent(
			/, the report goes on as written and does not become public\.$/u,
		);
		await expect(
			canvas.getByText(
				/^Once drafted, it can become a public issue at about \d{1,2}:\d{2} [ap]m unless the reporter keeps it private\.$/u,
			),
		).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Mark resolved" })).not.toBeInTheDocument();
		await expect(canvas.queryByRole("button", { name: "File on GitHub" })).not.toBeInTheDocument();
	},
});

/** The model is busy with other work: the card says so, and a private report names no public time. */
export const WaitingForModel = meta.story({
	args: { state: ready([waitingForModelFeedback], "IN_FLIGHT") },
	play: async ({ canvas, userEvent }) => {
		await openReports(canvas, userEvent);
		await expect(canvas.getByText("Private")).toBeVisible();
		await expect(
			canvas.getByText(
				/The AI model is busy with other work, so the draft waits for it\. Started/u,
			),
		).toBeVisible();
		await expect(canvas.queryByText(/becomes? a public issue/u)).not.toBeInTheDocument();
	},
});

/** The hold ended, but silent mode keeps the report from GitHub: it names no time to become public. */
export const WaitingForSilentMode = meta.story({
	args: { state: ready([silentModeFeedback], "IN_FLIGHT") },
	play: async ({ canvas, userEvent }) => {
		await openReports(canvas, userEvent);
		await expect(canvas.getByText(/Silent mode is on, so nothing goes to GitHub/u)).toBeVisible();
		await expect(canvas.queryByText(/becomes? a public issue/u)).not.toBeInTheDocument();
	},
});

/**
 * A held report shows when it becomes public and the model's draft: the title in view, the text
 * on request.
 */
export const Held = meta.story({
	args: { state: ready([heldFeedback], "IN_FLIGHT") },
	play: async ({ canvas, userEvent }) => {
		await openReports(canvas, userEvent);
		await expect(canvas.getByText("Public soon")).toBeVisible();
		await expect(canvas.getByText("Private for now")).toBeVisible();
		await expect(
			canvas.getByText(
				/becomes a public issue at about \d{1,2}:\d{2} [ap]m \(in about 4 minutes\) unless the reporter keeps it private or edits it/u,
			),
		).toBeVisible();
		await expect(canvas.getByText(heldFeedback.draftTitle)).toBeVisible();
		await expect(canvas.queryByText(heldFeedback.draftDescription)).not.toBeInTheDocument();
		await userEvent.click(
			canvas.getByRole("button", { name: `Issue draft: ${heldFeedback.draftTitle}` }),
		);
		await expectSettledVisible(await canvas.findByText(heldFeedback.draftDescription));
	},
});

export const UnconfirmedPublication = meta.story({
	args: {
		state: ready(
			[{ ...bugReport, state: "FILING", route: "PUBLIC", visibility: "UNKNOWN", canTriage: false }],
			"ALL",
		),
	},
	play: async ({ canvas, userEvent }) => {
		await openReports(canvas, userEvent);
		await expect(canvas.getByText("Visibility unknown")).toBeVisible();
		await expect(canvas.queryByText("Private")).toBeNull();
	},
});

export const UnconfirmedMove = meta.story({
	args: {
		state: ready([{ ...filedPublicFeedback, state: "STOPPED", visibility: "UNKNOWN" }], "ALL"),
	},
	play: async ({ canvas, userEvent }) => {
		await openReports(canvas, userEvent);
		await expect(canvas.getByText("Visibility unknown")).toBeVisible();
		await expect(canvas.getByRole("link", { name: /Check issue #412/u })).toHaveAttribute(
			"href",
			filedPublicFeedback.issueUrl,
		);
		await expect(canvas.queryByText("Public")).toBeNull();
	},
});

export const NothingOnItsWay = meta.story({
	args: { state: ready([], "IN_FLIGHT") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No reports in progress")).toBeVisible();
	},
});

/** An admin sees the issue, also a private one, with the words the reporter sees. */
export const OnGitHub = meta.story({
	args: { state: ready([filedPublicFeedback, filedPrivateFeedback], "ON_GITHUB") },
	play: async ({ canvas, userEvent }) => {
		await openReports(canvas, userEvent);
		await expect(canvas.getByRole("link", { name: /public issue #412/u })).toBeVisible();
		await expect(canvas.getByRole("link", { name: /private issue #18/u })).toBeVisible();
		await expect(canvas.getByText("Public")).toBeVisible();
		await expect(canvas.getByText("Private")).toBeVisible();
		await expect(
			canvas.getByText("It may be about a security problem, so it stays private."),
		).toBeVisible();
		await expect(
			canvas.getByRole("button", {
				name: "The issue as filed: Practice page jumps to the top when the filter changes",
			}),
		).toBeVisible();
		await expect(
			canvas.getByRole("button", { name: "The issue as filed: Report about session handling" }),
		).toBeVisible();
	},
});

/** A closed issue says how it was closed, in the reporter's words. */
export const Closed = meta.story({
	args: { state: ready([closedPublicFeedback], "RESOLVED") },
	play: async ({ canvas, userEvent }) => {
		await openReports(canvas, userEvent);
		await expect(
			canvas.getByRole("link", { name: "public issue #398 (opens in a new tab)" }),
		).toBeVisible();
		await expect(canvas.getByText(/Filed as/u)).toHaveTextContent(
			/Filed as public issue #398.*· Closed as done$/u,
		);
	},
});

/**
 * A private issue whose reporter allowed a public one after it was filed: the reason recorded then
 * no longer holds, so the card says what does.
 */
export const PrivateAllowedPublic = meta.story({
	args: { state: ready([privateAllowedFeedback], "ON_GITHUB") },
	play: async ({ canvas, userEvent }) => {
		await openReports(canvas, userEvent);
		await expect(canvas.getByText("Private")).toBeVisible();
		await expect(canvas.getByText("The reporter allows a public issue.")).toBeVisible();
		await expect(
			canvas.getByText("It stays private unless a maintainer publishes it."),
		).toBeVisible();
		await expect(canvas.queryByText(/not marked public/u)).not.toBeInTheDocument();
	},
});

export const NothingOnGitHub = meta.story({
	args: { state: ready([], "ON_GITHUB") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No open issues")).toBeVisible();
	},
});

/** A saved report that a destination can take now. */
export const CanFile = meta.story({
	args: { state: ready([{ ...bugReport, canFile: true }], "OPEN") },
	play: async ({ canvas, args, userEvent }) => {
		await openReports(canvas, userEvent);
		await userEvent.click(canvas.getByRole("button", { name: "File on GitHub" }));
		await expect(args.onFile).not.toHaveBeenCalled();
		const confirm = within(await screen.findByRole("alertdialog"));
		await userEvent.click(confirm.getByRole("button", { name: "File on GitHub" }));
		await expect(args.onFile).toHaveBeenCalledOnce();
		await waitFor(async () => expect(screen.queryByRole("alertdialog")).toBeNull());
	},
});

/** Its author was told only about the admins, so it moves as written and no model reads it. */
export const SavedBeforeDisclosure = meta.story({
	args: { state: ready([{ ...bugReport, canFile: true, savedBeforeDisclosure: true }], "OPEN") },
	play: async ({ canvas, userEvent }) => {
		await openReports(canvas, userEvent);
		await userEvent.click(canvas.getByRole("button", { name: "File on GitHub" }));
		const confirm = within(await screen.findByRole("alertdialog"));
		await expectSettledVisible(confirm.getByText(/No AI model reads it/u));
	},
});

export const Filing = meta.story({
	args: {
		state: ready([{ ...bugReport, canFile: true }], "OPEN"),
		filingIds: new Set([bugReport.id]),
	},
	play: async ({ canvas, userEvent }) => {
		await openReports(canvas, userEvent);
		await expect(canvas.getByRole("button", { name: "Filing…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const Resolved = meta.story({
	args: { state: ready(resolvedFeedback, "RESOLVED") },
	play: async ({ canvas, args, userEvent }) => {
		await openReports(canvas, userEvent);
		await expect(canvas.getByText(/Resolved by Ada Lovelace/u)).toBeVisible();

		await expect(canvas.getByText(/Resolved by Ada Lovelace/u)).toHaveTextContent(
			formatTime(resolvedBugReport.resolvedAt),
		);
		await userEvent.click(canvas.getByRole("button", { name: "Reopen" }));
		await expect(args.onTriage).toHaveBeenCalledWith(resolvedBugReport, false);
	},
});

export const ClosedByFormerAdmin = meta.story({
	args: { state: ready([{ ...resolvedBugReport, resolvedBy: undefined }], "RESOLVED") },
	globals: { theme: "dark" },
	play: async ({ canvas, userEvent }) => {
		await openReports(canvas, userEvent);
		await expect(canvas.getByText(/Resolved by a deleted account/u)).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Reopen" })).toBeVisible();
	},
});

export const Saving = meta.story({
	args: {
		state: ready(openFeedback, "OPEN"),
		pendingIds: new Set([bugReport.id]),
	},
	play: async ({ canvas, userEvent }) => {
		await openReports(canvas, userEvent);
		await expect(canvas.getByRole("button", { name: "Saving…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getAllByRole("button", { name: /Actions for/u })).toHaveLength(4);
	},
});

export const Empty = meta.story({
	args: { state: ready([], "OPEN") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No reports need your attention")).toBeVisible();
	},
});

export const EmptyResolved = meta.story({
	args: { state: ready([], "RESOLVED") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No closed reports yet")).toBeVisible();
	},
});

export const EmptyAll = meta.story({
	args: { state: ready([], "ALL") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No reports yet")).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
});

export const Error = meta.story({
	args: {
		state: {
			pending: false,
			status: "error",
			error: new TypeError("Failed to fetch"),
			onRetry: fn(),
		},
	},
});

/** Full report text and the issue copy wrap on a narrow screen. */
export const Reflow = meta.story({
	args: { state: ready([heldFeedback, filedPrivateFeedback, resolvedBugReport], "ALL") },
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		const report = within(canvas.getByRole("article", { name: /Bug.*Margaret Hamilton/u }));
		await userEvent.click(report.getByRole("button", { name: /^(?:Bug|Idea|General) from /u }));
		await expectSettledVisible(await report.findByText(resolvedBugReport.pagePath));
		await expectNoPageOverflow();
	},
});

function InboxStory(args: ComponentProps<typeof AdminFeedbackList>) {
	const [filter, setFilter] = useState<FeedbackStatusFilter>("OPEN");
	const [saved, setSaved] = useState([...openFeedback, resolvedBugReport]);
	const rows = {
		OPEN: saved.filter((r) => !r.resolvedAt),
		IN_FLIGHT: [heldFeedback],
		ON_GITHUB: [filedPublicFeedback],
		RESOLVED: saved.filter((r) => r.resolvedAt),
		ALL: [...saved, heldFeedback, filedPublicFeedback],
	};
	return (
		<PageLayout>
			<PageHeader title={PAGE_LABELS.reports} />
			<FeedbackReports status={filter} total={rows[filter].length} onChange={setFilter}>
				<AdminFeedbackList
					{...args}
					state={ready(rows[filter], filter)}
					onTriage={(item, resolved) =>
						setSaved((previous) =>
							previous.map((r) =>
								r.id === item.id
									? { ...r, resolvedAt: resolved ? resolvedBugReport.resolvedAt : undefined }
									: r,
							),
						)
					}
				/>
			</FeedbackReports>
		</PageLayout>
	);
}
export const Messages = meta.story({
	args: { state: ready(openFeedback, "OPEN") },
	render: (args) => <InboxStory {...args} />,
});
export const OpenMessage = meta.story({
	...Messages.input,
	play: async ({ canvas, userEvent }) => {
		const report = within(canvas.getByRole("article", { name: /Bug.*Grace Hopper/u }));
		await userEvent.click(report.getByRole("button", { name: /^(?:Bug|Idea|General) from /u }));
		await expectSettledVisible(await report.findByText(bugReport.pagePath));
	},
});
