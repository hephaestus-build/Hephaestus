import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { toast } from "@/lib/toast";
import { exampleReference, exampleWireReference } from "@/stories/integrations/test-data";

import type { SlackMonitoredChannel } from "@/api/types.gen";
import { ReadersNoticeDialog } from "@/areas/connections/admin/integrations/slack-channels/ReadersNoticeDialog";
import { server } from "@/mocks/server";

import { useSlackReadersNotice } from "./use-slack-readers-notice";

vi.mock("@/lib/toast", () => ({
	toast: { success: vi.fn(), info: vi.fn(), error: vi.fn() },
}));

const NOTICE = "*/workspaces/demo/slack/channels/readers-notice";

function channel(id: string, nativeLabel: string): SlackMonitoredChannel {
	return {
		id,
		slackTeamId: "T0000000000",
		slackChannelId: id,
		reference: exampleReference({ kind: "chat.channel", provider: "SLACK", id, nativeLabel }),
		consentState: "ACTIVE",
		consentAnnouncedAt: null,
		pauseReason: null,
		archived: false,
		readersNotice: "NOT_POSTED",
		readersNoticeAt: null,
		createdAt: new Date("2026-01-01T00:00:00Z"),
	};
}
const channels = [channel("C01", "#standup"), channel("C02", "#design")];

/** What the server answers for a channel: only the state of its notice matters here. */
function answered(id: string, readersNotice: SlackMonitoredChannel["readersNotice"]) {
	return {
		id,
		slackTeamId: "T0000000000",
		slackChannelId: id,
		reference: exampleWireReference({ kind: "chat.channel", provider: "SLACK", id }),
		consentState: "ACTIVE",
		consentAnnouncedAt: null,
		pauseReason: null,
		archived: false,
		readersNotice,
		readersNoticeAt: null,
		createdAt: "2026-01-01T00:00:00Z",
	};
}

const onRequested = vi.fn();

/** The page's wiring of the dialog: the hook reads and posts, the dialog shows. */
function Notice() {
	const notice = useSlackReadersNotice("demo", onRequested);
	return (
		<>
			<button type="button" onClick={() => notice.onOpen(["C01", "C02"])}>
				Open notice
			</button>
			<ReadersNoticeDialog
				selection={notice.selection}
				channels={channels}
				text={notice.text}
				onOpenChange={notice.onOpenChange}
				onPost={notice.onPost}
			/>
		</>
	);
}

function renderNotice() {
	const queryClient = new QueryClient({
		defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
	});
	render(
		<QueryClientProvider client={queryClient}>
			<Notice />
		</QueryClientProvider>,
	);
}

async function openAndPost() {
	fireEvent.click(screen.getByRole("button", { name: "Open notice" }));
	const dialog = await screen.findByRole("dialog");
	await within(dialog).findByText("Everyone who can open this channel can read it.");
	fireEvent.click(within(dialog).getByRole("button", { name: "Post in 2 channels" }));
}

describe("useSlackReadersNotice", () => {
	let reads = 0;
	beforeEach(() => {
		vi.clearAllMocks();
		reads = 0;
		server.use(
			http.get(NOTICE, () => {
				reads += 1;
				return HttpResponse.json({
					paragraphs: ["Everyone who can open this channel can read it."],
				});
			}),
		);
	});

	it("reads the words only when the dialog opens, posts the selected channels and closes", async () => {
		let body: unknown;
		server.use(
			http.post(NOTICE, async ({ request }) => {
				body = await request.json();
				return HttpResponse.json([answered("C01", "POSTING"), answered("C02", "POSTING")]);
			}),
		);
		renderNotice();
		expect(reads).toBe(0);

		await openAndPost();

		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		expect(body).toStrictEqual({ slackChannelIds: ["C01", "C02"] });
		expect(reads).toBe(1);
		expect(toast.success).toHaveBeenCalledWith("Notice requested");
		expect(onRequested).toHaveBeenCalledOnce();
	});

	it("says in how many channels the notice was not posted", async () => {
		server.use(
			http.post(NOTICE, () =>
				HttpResponse.json([answered("C01", "POSTING"), answered("C02", "FAILED")]),
			),
		);
		renderNotice();

		await openAndPost();

		await waitFor(() =>
			expect(toast.error).toHaveBeenCalledWith(
				"Couldn’t post the notice in 1 channel. Try again in that channel.",
			),
		);
		expect(toast.success).not.toHaveBeenCalled();
		expect(onRequested).toHaveBeenCalledOnce();
	});

	it("keeps the dialog open when the server refuses the request, and reads the channels again", async () => {
		server.use(
			http.post(NOTICE, () =>
				HttpResponse.json(
					{ status: 404, title: "Not Found", detail: "Slack is not connected." },
					{ status: 404 },
				),
			),
		);
		renderNotice();

		await openAndPost();

		await waitFor(() =>
			expect(toast.error).toHaveBeenCalledWith(
				"Couldn’t confirm the request. Check the channel list before retrying.",
				{
					description: "Slack is not connected.",
				},
			),
		);
		const dialog = screen.getByRole("dialog");
		await waitFor(() =>
			expect(
				within(dialog).getByRole<HTMLButtonElement>("button", { name: "Post in 2 channels" })
					.disabled,
			).toBe(false),
		);
		expect(onRequested).toHaveBeenCalledOnce();
	});
});
