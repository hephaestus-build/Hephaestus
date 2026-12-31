import { act, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { exampleReference } from "@/stories/integrations/test-data";

import type { SlackMonitoredChannel } from "@/api/types.gen";

import { deferred } from "@/test/async";
import {
	WorkspaceSlackChannelsSettings,
	type WorkspaceSlackChannelsSettingsProps,
} from "./WorkspaceSlackChannelsSettings";

const base = {
	slackTeamId: "T0000000000",
	consentAnnouncedAt: null,
	pauseReason: null,
	archived: false,
	readersNotice: "NOT_POSTED",
	readersNoticeAt: null,
	createdAt: new Date("2026-01-01T00:00:00Z"),
} satisfies Partial<SlackMonitoredChannel>;

const pending: SlackMonitoredChannel = {
	...base,
	id: "1",
	slackChannelId: "C01PENDING01",
	reference: exampleReference({
		kind: "chat.channel",
		provider: "SLACK",
		id: "C01PENDING01",
		nativeLabel: "#team-intro",
	}),
	consentState: "PENDING",
};

const active: SlackMonitoredChannel = {
	...base,
	id: "2",
	slackChannelId: "C02ACTIVE002",
	reference: exampleReference({
		kind: "chat.channel",
		provider: "SLACK",
		id: "C02ACTIVE002",
		nativeLabel: "#team-standup",
	}),
	consentState: "ACTIVE",
	consentAnnouncedAt: new Date("2026-02-01T00:00:00Z"),
};

const revoked: SlackMonitoredChannel = {
	...base,
	id: "3",
	slackChannelId: "C03REVOKED03",
	reference: exampleReference({
		kind: "chat.channel",
		provider: "SLACK",
		id: "C03REVOKED03",
		nativeLabel: "#team-legacy",
	}),
	consentState: "REVOKED",
};

const activating: SlackMonitoredChannel = {
	...base,
	id: "5",
	slackChannelId: "C05ACTIVAT05",
	reference: exampleReference({
		kind: "chat.channel",
		provider: "SLACK",
		id: "C05ACTIVAT05",
		nativeLabel: "#team-announcements",
	}),
	consentState: "ACTIVATING",
};

const failed: SlackMonitoredChannel = {
	...base,
	id: "6",
	slackChannelId: "C06FAILED006",
	reference: exampleReference({
		kind: "chat.channel",
		provider: "SLACK",
		id: "C06FAILED006",
		nativeLabel: "#team-alerts",
	}),
	consentState: "FAILED",
};

function setup(overrides: Partial<WorkspaceSlackChannelsSettingsProps> = {}) {
	const props = {
		hasSlackConnection: true,
		state: { status: "ready" } as const,
		channels: [pending, active],
		channelCandidates: [],
		onRegisterChannel: vi.fn<WorkspaceSlackChannelsSettingsProps["onRegisterChannel"]>(),
		onUpdateConsent: vi.fn<WorkspaceSlackChannelsSettingsProps["onUpdateConsent"]>(),
		onRemoveChannel: vi.fn<WorkspaceSlackChannelsSettingsProps["onRemoveChannel"]>(),
		readersNotice: {
			selection: null,
			text: { status: "ready" as const, paragraphs: [] },
			onOpen: vi.fn<WorkspaceSlackChannelsSettingsProps["readersNotice"]["onOpen"]>(),
			onOpenChange: vi.fn<WorkspaceSlackChannelsSettingsProps["readersNotice"]["onOpenChange"]>(),
			onPost: vi.fn<WorkspaceSlackChannelsSettingsProps["readersNotice"]["onPost"]>(),
		},
		consentHistory: { status: "ready" as const, events: [] },
		onHistoryOpenChange: vi.fn<WorkspaceSlackChannelsSettingsProps["onHistoryOpenChange"]>(),
		...overrides,
	};
	render(<WorkspaceSlackChannelsSettings {...props} />);
	return { props };
}

function openRowMenu(label: string) {
	fireEvent.click(screen.getByRole("button", { name: new RegExp(`actions for #${label}`, "iu") }));
}

describe("WorkspaceSlackChannelsSettings — reversible row actions swallow rejections", () => {
	it("does not leak an unhandled rejection when Pause's consent update fails", async () => {
		const onRejection = vi.fn<(reason: unknown) => void>();
		process.on("unhandledRejection", onRejection);
		try {
			const onUpdateConsent = vi
				.fn<WorkspaceSlackChannelsSettingsProps["onUpdateConsent"]>()
				.mockRejectedValue(new Error("boom"));
			setup({ channels: [active], onUpdateConsent });
			openRowMenu("team-standup");
			fireEvent.click(await screen.findByRole("menuitem", { name: /^pause$/iu }));

			await waitFor(() => expect(onUpdateConsent).toHaveBeenCalledOnce());
			// Let unhandled rejections surface on the next event-loop turn while React finishes closing the menu.
			await act(async () => {
				const elapsed = deferred();
				// oxlint-disable-next-line no-restricted-globals -- an unhandled rejection surfaces on the next event-loop turn
				setTimeout(elapsed.resolve, 0);
				await elapsed.promise;
			});
			expect(onRejection).not.toHaveBeenCalled();
		} finally {
			process.off("unhandledRejection", onRejection);
		}
	});

	it("does not leak an unhandled rejection when Set up again's re-register fails", async () => {
		const onRejection = vi.fn<(reason: unknown) => void>();
		process.on("unhandledRejection", onRejection);
		try {
			const onRegisterChannel = vi
				.fn<WorkspaceSlackChannelsSettingsProps["onRegisterChannel"]>()
				.mockRejectedValue(new Error("boom"));
			setup({ channels: [revoked], onRegisterChannel });
			openRowMenu("team-legacy");
			fireEvent.click(await screen.findByRole("menuitem", { name: /set up again/iu }));

			await waitFor(() => expect(onRegisterChannel).toHaveBeenCalledOnce());
			await act(async () => {
				const elapsed2 = deferred();
				// oxlint-disable-next-line no-restricted-globals -- an unhandled rejection surfaces on the next event-loop turn
				setTimeout(elapsed2.resolve, 0);
				await elapsed2.promise;
			});
			expect(onRejection).not.toHaveBeenCalled();
		} finally {
			process.off("unhandledRejection", onRejection);
		}
	});
});

describe("WorkspaceSlackChannelsSettings — Slack channel picker", () => {
	it("lets admins set up a revoked channel again", async () => {
		const { props } = setup({ channels: [revoked] });
		openRowMenu("team-legacy");

		fireEvent.click(await screen.findByRole("menuitem", { name: /set up again/iu }));

		expect(props.onRegisterChannel).toHaveBeenCalledWith({
			slackChannelId: revoked.slackChannelId,
			channelName: "team-legacy",
		});
	});
});

describe("WorkspaceSlackChannelsSettings — ACTIVATING state", () => {
	it("keeps removal and history available while activation is in progress", async () => {
		setup({ channels: [activating] });
		openRowMenu("team-announcements");
		await screen.findByRole("menuitem", { name: /view history/iu });
		screen.getByRole("menuitem", { name: /remove and erase/iu });
		expect(
			screen.queryByRole("menuitem", { name: /activate monitoring|retry activation/iu }),
		).toBeNull();
	});
});

describe("WorkspaceSlackChannelsSettings — FAILED state retry", () => {
	it("opens the activation dialog with retry copy and queues the request on confirm", async () => {
		const { props } = setup({ channels: [failed] });
		openRowMenu("team-alerts");

		fireEvent.click(await screen.findByRole("menuitem", { name: /retry activation/iu }));

		const dialog = await screen.findByRole("dialog");
		expect(dialog.textContent).toMatch(/retry activation for/iu);
		expect(dialog.textContent).toMatch(/confirm or post a visible announcement/iu);

		fireEvent.click(within(dialog).getByRole("button", { name: /^retry activation$/iu }));

		await waitFor(() =>
			expect(props.onUpdateConsent).toHaveBeenCalledWith({
				slackChannelId: failed.slackChannelId,
				consentState: "ACTIVE",
			}),
		);
	});
});
