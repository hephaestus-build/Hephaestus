import { expect, fn, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import {
	GITHUB_TRACE,
	HISTORICAL_ROW,
	LONG_PAGE,
	MET_ROW,
	NO_FEEDBACK,
	NOT_MET_ROW,
	OWN_PAGE,
	OWN_TRACE,
	READY,
	READY_ADMIN,
	READY_ON_GITHUB,
	UNREADABLE_ROW,
	WEB_APP,
	WORK_FEEDBACK,
} from "~/components/report/fixtures";
import {
	PageReport,
	type PageReportProps,
	WRITTEN_BY_HEPHAESTUS,
} from "~/components/report/PageReport";
import { REPORT_ROW_HEIGHT } from "~/shared/frame-messages";
import { expectNoHorizontalOverflow } from "~/stories/reflow";

const ADMIN_ON_GITHUB = {
	...READY_ADMIN,
	item: READY_ON_GITHUB.item,
	trace: READY_ON_GITHUB.trace,
	pageUrl: READY_ON_GITHUB.pageUrl,
};

/**
 * The practice review on a work's own page, as it sits in the provider's content column: the box the
 * page draws around the frame (`content/report.css`), then the frame's content in the provider's
 * neutrals (`parameters.provider`, GitHub unless a story says otherwise).
 */
const meta = preview.meta({
	component: PageReport,
	tags: ["autodocs"],
	parameters: { layout: "fullscreen", provider: "github" },
	decorators: [
		(Story) => (
			<div className="max-w-3xl overflow-hidden rounded-md border border-border">
				<Story />
			</div>
		),
	],
	args: {
		state: READY_ON_GITHUB,
		feedback: { status: "ready", data: WORK_FEEDBACK },
		results: { status: "ready", data: OWN_PAGE },
		activity: undefined,
		webAppOrigin: WEB_APP,
		expanded: false,
		onToggle: fn(),
		onRetry: fn(),
		onRetryResults: fn(),
		onOpenSettings: fn(),
		onChooseWorkspace: fn(),
		onAction: fn(),
	},
});

function resultRows(section: HTMLElement) {
	return within(section)
		.getAllByRole("listitem")
		.filter((item) => item.closest("[aria-label='Problems']") === null);
}

/** The collapsed line's own box, which the page sizes the frame to. */
function row(canvasElement: HTMLElement): HTMLElement {
	const element = canvasElement.querySelector<HTMLElement>("h2")?.parentElement;
	if (element === null || element === undefined) {
		throw new Error("No report line");
	}
	return element;
}

/**
 * A developer on their pull request: the line says how many comments Hephaestus posted for them and
 * when the work was reviewed, with the one action beside it. Everyone sees this first, admins too.
 */
export const Default = meta.story({
	play: async ({ canvas, canvasElement, args }) => {
		const toggle = canvas.getByRole("button", { expanded: false });
		await expect(toggle).toHaveAccessibleName(
			/^Practice review 3 comments for you · reviewed .+ ago$/u,
		);
		await expect(row(canvasElement).getBoundingClientRect().height).toBe(REPORT_ROW_HEIGHT);
		// Primer's small default button, not the web app's.
		const request = canvas.getByRole("button", { name: "Request review" });
		await expect(getComputedStyle(request).height).toBe("28px");
		await expect(getComputedStyle(request).borderTopLeftRadius).toBe("6px");
		await userEvent.click(request);
		await expect(args.onAction).toHaveBeenCalledWith({ kind: "request-review" });
		await userEvent.click(toggle);
		await expect(args.onToggle).toHaveBeenCalledOnce();
	},
});

/**
 * Every state's collapsed line is one height, and carries the Hephaestus mark, so the page, which
 * can measure the frame, learns nothing from it, and nothing here passes for the provider's own status.
 */
export const OneHeightInEveryState = meta.story({
	render: (args) => {
		const states: Partial<PageReportProps>[] = [
			{ state: { status: "loading" } },
			{ state: { status: "failed", message: "We could not reach Hephaestus." } },
			{ state: { status: "signed-out", instanceHost: "hephaestus.example.test" } },
			{ state: { status: "not-found", instanceHost: "hephaestus.example.test" } },
			{ feedback: { status: "ready", data: NO_FEEDBACK } },
			{ feedback: { status: "error", message: "We could not load." } },
			{ activity: "RUNNING" },
		];
		return (
			<div className="flex flex-col divide-y divide-border">
				{states.map((state, index) => (
					<div key={index} data-state>
						<PageReport {...args} {...state} />
					</div>
				))}
			</div>
		);
	},
	play: async ({ canvasElement }) => {
		const heights = [...canvasElement.querySelectorAll<HTMLElement>("[data-state] > div")].map(
			(element) => element.getBoundingClientRect().height,
		);
		await expect(heights).toHaveLength(7);
		await expect(new Set(heights)).toStrictEqual(new Set([REPORT_ROW_HEIGHT]));
		for (const status of canvasElement.querySelectorAll("[data-tone]")) {
			await expect(status.querySelector("img")).not.toBeNull();
		}
	},
});

/**
 * Opened, the report is flat, as a merge request report's second level: the way to each comment,
 * then what the review concluded about the reader's work, then when and where the rest is. Only the
 * line opens and closes; nothing inside opens further, and no heading repeats what the line says.
 */
export const Opened = meta.story({
	args: { expanded: true },
	play: async ({ canvas }) => {
		// The line is the only disclosure.
		await expect(canvas.getAllByRole("button", { expanded: true })).toHaveLength(1);
		await expect(canvas.queryByRole("button", { expanded: false })).toBeNull();
		await expect(canvas.queryByRole("heading", { name: /Feedback for you/u })).toBeNull();
		// Hephaestus wrote the observations and comments, and the report says so in words.
		await expect(canvas.getByText(WRITTEN_BY_HEPHAESTUS)).toBeVisible();
		const comments = canvas.getByRole("list", { name: "Comments for you" });
		const links = within(comments).getAllByRole("link");
		// Where each comment is, is the link to it; the provider's page shows it, never this report.
		await expect(links.map((link) => link.textContent)).toStrictEqual([
			"Summary comment",
			"\u2068src/login/LoginScreen.tsx\u2069:12–18 · After",
		]);
		for (const link of links) {
			await expect(link).toHaveAttribute("target", "_top");
			await expect(link.getAttribute("href")).toMatch(
				/^https:\/\/github\.com\/HephaestusTest\/lifecycle-validation\/pull\/1#/u,
			);
		}
		await expect(within(comments).getByText(/no link recorded/u)).toBeVisible();
		await expect(within(comments).getAllByRole("listitem")[0]).toHaveTextContent(
			/^Summary comment\u2068Explain the change\u2069, \u2068Small, focused changes\u2069 · \d+ min\. ago$/u,
		);
		// Posted while the rest of its feedback failed: no practice is claimed for it.
		await expect(within(comments).getAllByRole("listitem")[2]).toHaveTextContent(
			/^\u2068src\/login\/login\.css\u2069:4 · no link recordedFeedback · \d+ min\. ago$/u,
		);
		const results = canvas.getByRole("region", { name: "Your observations" });
		await expect(resultRows(results)).toHaveLength(5);
		await expect(within(results).getByText("Not met · 2 problems · Major")).toBeVisible();
		await expect(within(results).getByText(/^Not met · Minor/u)).toBeVisible();
		await expect(within(results).getByText("Met", { exact: true })).toBeVisible();
		await expect(within(results).getByText("Does not apply", { exact: true })).toBeVisible();
		await expect(within(results).getByText("Could not determine", { exact: true })).toBeVisible();
		await expect(
			within(results).getByText(/We cannot verify what this observation was based on/u),
		).toBeVisible();
		// When, precisely, and at which commit; the rest is in Hephaestus.
		await expect(canvas.getByText(/^Reviewed .+ at 4f2a9c1\.$/u)).toBeVisible();
		await expect(canvas.getByRole("link", { name: /Open in Hephaestus/u })).toHaveAttribute(
			"href",
			READY.links.trace,
		);
		await expect(canvas.queryByRole("link", { name: /Review details/u })).toBeNull();
		await expect(canvas.getAllByRole("button", { name: "Request review" })).toHaveLength(1);
	},
});

/** On the changes, a comment on lines comes before the summary, as the reader is reading lines. */
export const OnTheChanges = meta.story({
	args: { expanded: true, state: { ...READY_ON_GITHUB, view: "changes" } },
	play: async ({ canvas }) => {
		const comments = within(canvas.getByRole("list", { name: "Comments for you" }));
		const items = comments.getAllByRole("listitem");
		await expect(items[0]).toHaveTextContent("\u2068src/login/LoginScreen.tsx\u2069:12–18");
		await expect(items.at(-1)).toHaveTextContent("Summary comment");
	},
});

/** No comment for the reader: the line says exactly that, and no empty list is drawn. */
export const NoFeedbackForYou = meta.story({
	args: { expanded: true, feedback: { status: "ready", data: NO_FEEDBACK } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { expanded: true })).toHaveAccessibleName(
			/No recorded comments for you · reviewed/u,
		);
		await expect(canvas.queryByRole("list", { name: "Comments for you" })).toBeNull();
		await expect(canvas.queryByText(/clean|all good|no problems/iu)).toBeNull();
	},
});

export const ReviewStatusUnavailable = meta.story({
	args: {
		expanded: true,
		state: { ...READY_ON_GITHUB, trace: null },
		feedback: { status: "ready", data: NO_FEEDBACK },
		results: { status: "ready", data: { ...OWN_PAGE, rows: [], total: 0 } },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { expanded: true })).toHaveAccessibleName(
			"Practice review No recorded comments for you · review status unavailable",
		);
		// No comment and no observation shows, so nothing is labelled as written by Hephaestus.
		await expect(canvas.queryByText(WRITTEN_BY_HEPHAESTUS)).toBeNull();
		await expect(
			canvas.getByText("No review history is available for your account on this work."),
		).toBeVisible();
		await expect(canvas.getByText("No observations about your work here.")).toBeVisible();
	},
});

/** The server could not read the trace, which says nothing about whether a review exists. */
export const ReviewStatusNotLoaded = meta.story({
	args: {
		expanded: true,
		state: { ...READY_ON_GITHUB, trace: undefined },
		feedback: { status: "ready", data: NO_FEEDBACK },
		results: { status: "ready", data: { ...OWN_PAGE, rows: [], total: 0 } },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load your review status.")).toBeVisible();
		await expect(canvas.queryByText(/No review history/u)).toBeNull();
	},
});

/** A newer server can send a value that this build has never heard of. The report still renders. */
export const ValuesFromANewerServer = meta.story({
	args: {
		expanded: true,
		feedback: {
			status: "ready",
			data: {
				...WORK_FEEDBACK,
				comments: WORK_FEEDBACK.comments.map((comment) => ({
					...comment,
					kind: "THREAD_NOTE",
				})),
			},
		},
		results: {
			status: "ready",
			data: { ...OWN_PAGE, rows: [{ ...MET_ROW, outcome: "PARTLY_MET" }], total: 1 },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Comments for you" })).toBeVisible();
		await expect(canvas.getByText("A comment on this work")).toBeVisible();
		await expect(canvas.queryByText("Summary comment")).toBeNull();
		await expect(canvas.getByText("Unknown", { exact: true })).toBeVisible();
	},
});

export const CommentsWithoutResults = meta.story({
	args: {
		expanded: true,
		results: { status: "ready", data: { ...OWN_PAGE, rows: [], total: 0 } },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Comments for you" })).toBeVisible();
		await expect(canvas.queryByRole("region", { name: "Your observations" })).toBeNull();
	},
});

export const FeedbackLoading = meta.story({
	args: { expanded: true, feedback: { status: "loading" }, results: { status: "loading" } },
});

export const FeedbackFailed = meta.story({
	args: {
		expanded: true,
		feedback: {
			status: "error",
			message: "We could not get an answer from Hephaestus. Try again in a moment.",
		},
	},
	play: async ({ canvas, args }) => {
		await expect(canvas.getByRole("button", { expanded: true })).toHaveAccessibleName(
			/We could not load your comments/u,
		);
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(args.onRetry).toHaveBeenCalledOnce();
	},
});

export const ResultsFailed = meta.story({
	args: {
		expanded: true,
		results: {
			status: "error",
			message: "We could not reach Hephaestus. Check your connection, then try again.",
		},
	},
	play: async ({ canvas, args }) => {
		const results = canvas.getByRole("region", { name: "Your observations" });
		await userEvent.click(within(results).getByRole("button", { name: "Retry" }));
		await expect(args.onRetryResults).toHaveBeenCalledOnce();
		await expect(args.onRetry).not.toHaveBeenCalled();
	},
});

/** Problem details stay in the web app; the report lists summaries without expansion. */
export const ProblemsUnderAResult = meta.story({
	args: {
		expanded: true,
		results: { status: "ready", data: { ...OWN_PAGE, rows: [NOT_MET_ROW, MET_ROW], total: 2 } },
	},
	play: async ({ canvas }) => {
		const results = canvas.getByRole("region", { name: "Your observations" });
		await expect(within(results).getByText("Not met · 2 problems · Major")).toBeVisible();
		const problems = within(results).getByRole("list", { name: "Problems" });
		const items = within(problems).getAllByRole("listitem");
		await expect(items.map((item) => item.textContent)).toStrictEqual(
			NOT_MET_ROW.problems.map((problem) => problem.summary),
		);
		await expect(within(results).queryByRole("button", { name: /problem/iu })).toBeNull();
		await expect(within(results).queryByRole("link")).toBeNull();
	},
});

/**
 * Each row says only what is known about it: a current row says nothing, an unverifiable one says why. A row
 * from a server that sends no reason says only what every reason shares.
 */
export const ObservationsThatCannotBeChecked = meta.story({
	args: {
		expanded: true,
		results: {
			status: "ready",
			data: {
				...OWN_PAGE,
				rows: [
					MET_ROW,
					UNREADABLE_ROW,
					HISTORICAL_ROW,
					{
						...NOT_MET_ROW,
						currentness: "UNVERIFIABLE",
						unverifiableReason: undefined,
						capturedAt: undefined,
					},
				],
				total: 4,
			},
		},
	},
	play: async ({ canvas }) => {
		const results = canvas.getByRole("region", { name: "Your observations" });
		const [current, unreadable, missing, older] = resultRows(results);
		await expect(current).not.toHaveTextContent(/cannot|could not/u);
		await expect(unreadable).toHaveTextContent(
			/We could not read the current work to check this observation\. It is based on the work as of \d{1,2} \w+ \d{4}, \d{1,2}:\d{2} [ap]m\./u,
		);
		await expect(missing).toHaveTextContent("We cannot verify what this observation was based on.");
		await expect(older).toHaveTextContent(
			"We cannot check this observation against the current work.",
		);
	},
});

/** A long first page: the first rows, the rest on request, and what the page holds said plainly. */
export const ManyResults = meta.story({
	args: { expanded: true, results: { status: "ready", data: LONG_PAGE } },
	play: async ({ canvas }) => {
		const results = canvas.getByRole("region", { name: "Your observations" });
		await expect(resultRows(results)).toHaveLength(5);
		await userEvent.click(within(results).getByRole("button", { name: "Show 20 more" }));
		await expect(resultRows(results)).toHaveLength(25);
		await expect(within(results).getByText("Showing the 25 most severe of 40.")).toBeVisible();
	},
});

export const FirstRequestWaiting = meta.story({
	args: {
		expanded: true,
		activity: "QUEUED",
		state: {
			...READY,
			trace: {
				...OWN_TRACE,
				review: {
					...OWN_TRACE.review,
					origin: "REQUEST",
					status: "QUEUED",
					completedAt: undefined,
				},
				events: [],
			},
		},
		feedback: { status: "ready", data: NO_FEEDBACK },
		results: { status: "ready", data: { ...OWN_PAGE, rows: [], total: 0 } },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { expanded: true })).toHaveAccessibleName(
			"Practice review Review waiting · No recorded comments for you",
		);
	},
});

export const ReviewRunning = meta.story({
	args: { activity: "RUNNING", expanded: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { expanded: true })).toHaveAccessibleName(
			/^Practice review Review running · 3 comments for you/u,
		);
		await expect(canvas.getByRole("button", { name: "Request review" })).toBeVisible();
	},
});

/** A partial review must not imply an outcome for practices it did not cover, nor that it stopped. */
export const ReviewIncomplete = meta.story({
	args: {
		expanded: true,
		state: {
			...READY_ON_GITHUB,
			trace: { ...GITHUB_TRACE, review: { ...GITHUB_TRACE.review, status: "PARTIAL" } },
		},
	},
	play: async ({ canvas }) => {
		// A partial review is said on the line itself, not only inside.
		await expect(canvas.getByRole("button", { expanded: true })).toHaveAccessibleName(
			/· review partial$/u,
		);
	},
});

export const ReviewFailed = meta.story({
	args: {
		expanded: true,
		state: {
			...READY_ON_GITHUB,
			trace: {
				...GITHUB_TRACE,
				review: { ...GITHUB_TRACE.review, status: "FAILED", completedAt: undefined },
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { expanded: true })).toHaveAccessibleName(
			/^Practice review 3 comments for you · review failed$/u,
		);
		await expect(canvas.getByText(/^The review stopped before it finished\./u)).toBeVisible();
	},
});

export const MetWithoutSummary = meta.story({
	args: {
		expanded: true,
		results: {
			status: "ready",
			data: { ...OWN_PAGE, rows: [{ ...MET_ROW, summary: undefined }], total: 1 },
		},
	},
	play: async ({ canvas }) => {
		const results = canvas.getByRole("region", { name: "Your observations" });
		await expect(resultRows(results)).toHaveLength(1);
		await expect(resultRows(results)[0]).toHaveTextContent(/^Small, focused changesMet$/u);
	},
});

/** Admins see only their own results here; Review details opens what the workspace's admins may read in the web app. */
export const WorkspaceAdmin = meta.story({
	args: { state: ADMIN_ON_GITHUB, expanded: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /Review details/u })).toHaveAttribute(
			"href",
			ADMIN_ON_GITHUB.links.reviewDetails,
		);
		await expect(canvas.queryByRole("button", { name: /Manage/u })).toBeNull();
		await expect(canvas.getAllByRole("button", { expanded: true })).toHaveLength(1);
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" }, expanded: true } });

export const LoadFailed = meta.story({
	args: { state: { status: "failed", message: "We could not reach Hephaestus." } },
	play: async ({ canvas, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(args.onRetry).toHaveBeenCalledOnce();
	},
});

/** Opened, a failure explains itself once and keeps the line's one Retry. */
export const LoadFailedOpened = meta.story({
	args: {
		state: { status: "failed", message: "We could not reach Hephaestus." },
		expanded: true,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("button", { name: "Retry" })).toHaveLength(1);
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not reach Hephaestus.");
	},
});

/** Chrome updated the extension ahead of the server: the report says so, and offers no retry. */
export const ServerTooOld = meta.story({
	args: {
		state: {
			status: "server-too-old",
			instanceHost: "hephaestus.build",
			serverVersion: "0.95.1",
			oldestServer: "1.0.0",
		},
		expanded: true,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This server is too old for this extension")).toBeVisible();
		await expect(canvas.getByText(/runs version 0\.95\.1/u)).toBeVisible();
		await expect(canvas.getByText(/ask your instance operator/u)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Retry" })).toBeNull();
	},
});

const oldExtension = {
	status: "extension-too-old",
	instanceHost: "hephaestus.build",
	extensionVersion: "1.0.0-rc.9",
	oldestExtension: "1.0.0-rc.10",
	installation: "unpacked",
} as const;

export const ExtensionTooOldRow = meta.story({
	args: { state: oldExtension },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This extension is too old for this server")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Retry" })).toBeNull();
	},
});

export const ExtensionTooOld = meta.story({
	args: { state: oldExtension, expanded: true },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/needs extension version 1\.0\.0-rc\.10 or newer/u),
		).toBeVisible();
		await expect(canvas.getByText(/reload the extension/u)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Retry" })).toBeNull();
	},
});

export const ManagedExtensionTooOld = meta.story({
	args: { state: { ...oldExtension, installation: "managed" }, expanded: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Ask your organization/u)).toBeVisible();
		await expect(canvas.queryByText(/reload the extension/u)).toBeNull();
	},
});

export const SignedOut = meta.story({
	args: { state: { status: "signed-out", instanceHost: "hephaestus.build" }, expanded: true },
	play: async ({ canvas, args }) => {
		// The line's action is the only one; the explanation below does not repeat it.
		await expect(canvas.getAllByRole("button", { name: "Sign in" })).toHaveLength(1);
		await userEvent.click(canvas.getByRole("button", { name: "Sign in" }));
		await expect(args.onOpenSettings).toHaveBeenCalledOnce();
	},
});

export const NotConnected = meta.story({
	args: { state: { status: "not-configured" }, expanded: true },
});

export const UnsupportedPage = meta.story({
	args: { state: { status: "unsupported-page" }, expanded: true },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Open a code change or issue to see its practice review."),
		).toBeVisible();
	},
});

export const NotAvailable = meta.story({
	args: {
		state: { status: "not-found", instanceHost: "hephaestus.build" },
		expanded: true,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { expanded: true })).toHaveAccessibleName(
			"Practice review Not available for this work",
		);
		await expect(canvas.queryByRole("button", { name: /Request/u })).toBeNull();
	},
});

export const ChooseWorkspace = meta.story({
	args: {
		state: {
			status: "choose-workspace",
			instanceHost: "hephaestus.build",
			candidates: [
				{ slug: "intro-course", displayName: "Intro Course 2026" },
				{ slug: "research", displayName: "Research group" },
			],
			unavailable: [],
		},
		expanded: true,
	},
	play: async ({ canvas, args }) => {
		await userEvent.click(canvas.getByRole("radio", { name: "Research group" }));
		await expect(args.onChooseWorkspace).toHaveBeenCalledWith("research");
	},
});

/**
 * A workspace that could not be asked may follow the work too: the line and the opened report both say
 * so beside the answer of the workspace that was asked.
 */
export const WorkspaceNotAsked = meta.story({
	args: {
		state: {
			...READY_ON_GITHUB,
			unavailable: [{ slug: "research", displayName: "Research group" }],
		},
		expanded: true,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { expanded: true })).toHaveAccessibleName(
			/Could not ask \u2068Research group\u2069/u,
		);
		await expect(
			canvas.getByText("We could not ask \u2068Research group\u2069 about this work."),
		).toBeVisible();
	},
});

/** The reader's chosen workspace could not be asked: they choose, and no other is taken for them. */
export const ChosenWorkspaceNotAsked = meta.story({
	args: {
		state: {
			status: "choose-workspace",
			instanceHost: "hephaestus.build",
			candidates: [{ slug: "intro-course", displayName: "Intro Course 2026" }],
			unavailable: [{ slug: "research", displayName: "Research group" }],
		},
		expanded: true,
	},
	play: async ({ canvas, args }) => {
		await expect(
			canvas.getByText("We could not ask \u2068Research group\u2069 about this work."),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("radio", { name: "Intro Course 2026" }));
		await expect(args.onChooseWorkspace).toHaveBeenCalledWith("intro-course");
	},
});

/**
 * At 320px (and so at 200% zoom on a 640px column) the report keeps its width for reading: no second
 * level indent, the request moved from the line to the report's end, and nothing scrolls sideways.
 */
export const OnANarrowWindow = meta.story({
	args: { expanded: true },
	parameters: { reflow: true },
	play: async ({ canvas, canvasElement }) => {
		await expectNoHorizontalOverflow(canvasElement);
		const requests = canvas.getAllByRole("button", { name: "Request review" });
		await expect(requests.filter((request) => request.checkVisibility())).toHaveLength(1);
		await expect(canvasElement.querySelector("[data-tone] img")).toBeVisible();
		const item = within(canvas.getByRole("list", { name: "Comments for you" })).getAllByRole(
			"listitem",
		)[0];
		await expect(item === undefined ? "" : getComputedStyle(item).paddingLeft).toBe("16px");
	},
});

/** Wide, the second level lines up with the line's text past its status. */
export const Indented = meta.story({
	args: { expanded: true },
	play: async ({ canvas }) => {
		const item = within(canvas.getByRole("list", { name: "Comments for you" })).getAllByRole(
			"listitem",
		)[0];
		await expect(item === undefined ? "" : getComputedStyle(item).paddingLeft).toBe("48px");
	},
});

export const OnGitLabDark = meta.story({
	args: { state: READY, expanded: true, feedback: { status: "ready", data: NO_FEEDBACK } },
	parameters: { provider: "gitlab" },
	globals: { theme: "dark" },
	play: async ({ canvas }) => {
		// GitLab's medium default button, not Primer's or the web app's.
		const request = canvas.getAllByRole("button", { name: "Request review" })[0];
		await expect(request === undefined ? "" : getComputedStyle(request).height).toBe("32px");
		await expect(request === undefined ? "" : getComputedStyle(request).borderTopLeftRadius).toBe(
			"4px",
		);
	},
});

export const OnGitHubDimmed = meta.story({
	args: { expanded: true },
	parameters: { palette: "dark_dimmed" },
	globals: { theme: "dark" },
});

export const FeedbackNotWritten = meta.story({
	args: {
		expanded: true,
		state: {
			...READY_ON_GITHUB,
			trace: {
				...GITHUB_TRACE,
				review: {
					...GITHUB_TRACE.review,
					status: "COMPLETE",
					feedbackAfterReview: { work: "NOT_WRITTEN" },
				},
			},
		},
	},
});
