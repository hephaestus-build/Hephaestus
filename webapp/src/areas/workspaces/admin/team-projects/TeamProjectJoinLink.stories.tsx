import { useState } from "react";
import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import {
	endStandInRequests,
	expectPendingKeepsFocus,
	openConfirmByKeyboard,
	standInRequest,
} from "@/stories/confirm-by-keyboard";
import { expectNoPageOverflow } from "@/stories/reflow";

import { RevokeTeamProjectJoinLinkDialog } from "./RevokeTeamProjectJoinLinkDialog";
import type { TeamProjectRow } from "./team-projects";
import { TeamProjectJoinLink, type TeamProjectJoinLinkState } from "./TeamProjectJoinLink";

const URL = "https://hephaestus.example.org/join/acme#made-up-token-for-the-story-0123456789abcdef";

const meta = preview.meta({
	component: TeamProjectJoinLink,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		teamName: "Wayfinding",
		state: {
			status: "ready",
			url: URL,
			expiresAt: new Date(2027, 0, 18, 12),
			onlyCurrentMembersCanJoin: false,
		},
		onCreate: fn(),
		onCopy: fn(),
		onRevoke: fn(),
	},
});

/** The link to send, when it ends and who it lets in. Revoke only asks the parent to confirm. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const link = canvas.getByRole("textbox", { name: "Join link" });
		await expect(link).toHaveValue(URL);
		await expect(link).toHaveAccessibleDescription(
			"Stops working on 18 January 2027. A person who joins with it also becomes a member of this workspace.",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Copy link of Team Wayfinding" }));
		await expect(args.onCopy).toHaveBeenCalledWith(URL);
		await userEvent.click(canvas.getByRole("button", { name: "Revoke link of Team Wayfinding" }));
		await expect(args.onRevoke).toHaveBeenCalledOnce();
	},
});

/** GitHub or GitLab supplies the members, so the link lets in no one who is not a member already. */
export const CurrentMembersOnly = meta.story({
	args: {
		state: {
			status: "ready",
			url: URL,
			expiresAt: new Date(2027, 0, 18, 12),
			onlyCurrentMembersCanJoin: true,
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/Only current members of this workspace can join with it/u),
		).toBeVisible();
	},
});

/** Nobody can join while the team mentor is off, so the link can be revoked but not copied. */
export const MentorOff = meta.story({
	args: { mentorOff: true },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText(/before 18 January 2027, the link works again/u)).toBeVisible();
		await expect(canvas.queryByRole("textbox")).toBeNull();
		await expect(canvas.queryByRole("button", { name: /^Copy link/u })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Revoke link of Team Wayfinding" }));
		await expect(args.onRevoke).toHaveBeenCalledOnce();
	},
});

/** Without a link there is nothing to revoke, and no link to create while the team mentor is off. */
export const MentorOffWithoutLink = meta.story({
	args: { mentorOff: true, state: { status: "none" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No join link.")).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

/** The team has no working link: none was made, or it ended or was revoked. */
export const Empty = meta.story({
	args: { state: { status: "none" } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: "Create join link for Team Wayfinding" }),
		);
		await expect(args.onCreate).toHaveBeenCalledOnce();
	},
});

export const Creating = meta.story({
	args: { state: { status: "none" }, pending: true },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: "Create join link for Team Wayfinding" }),
		);
		await expect(args.onCreate).not.toHaveBeenCalled();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("textbox")).toBeNull();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

const retry = fn();

export const LoadError = meta.story({
	args: {
		state: {
			status: "error",
			error: new globalThis.Error("Network error"),
			pending: false,
			onRetry: retry,
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("The join link could not load")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retry).toHaveBeenCalledOnce();
	},
});

const TEAM: TeamProjectRow = { id: "wayfinding", name: "Wayfinding", members: [] };

/** The page's part: after a create and after a revoke, the section reads the link again. */
function JoinLinkThatChanges({
	link,
	onCopy,
}: {
	link: TeamProjectJoinLinkState;
	onCopy: (url: string) => void;
}) {
	const [state, setState] = useState<TeamProjectJoinLinkState>({ status: "none" });
	const [pending, setPending] = useState(false);
	const [revoking, setRevoking] = useState<TeamProjectRow | null>(null);
	const change = async (next: TeamProjectJoinLinkState) => {
		setPending(true);
		await standInRequest();
		setPending(false);
		setState({ status: "loading" });
		await standInRequest();
		setState(next);
	};
	return (
		<>
			<TeamProjectJoinLink
				teamName={TEAM.name}
				state={state}
				pending={pending}
				onCreate={() => {
					void change(link);
				}}
				onCopy={onCopy}
				onRevoke={() => setRevoking(TEAM)}
			/>
			<RevokeTeamProjectJoinLinkDialog
				team={revoking}
				onConfirm={() => {
					void change({ status: "none" });
				}}
				onClose={() => setRevoking(null)}
			/>
		</>
	);
}

/**
 * Creating and revoking a link from the keyboard. The button keeps focus while its request runs. Then it leaves the
 * page, and focus goes to the section's heading, not to the page.
 */
export const CreateAndRevokeByKeyboard = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	render: ({ state, onCopy }) => <JoinLinkThatChanges link={state} onCopy={onCopy} />,
	play: async ({ canvas, canvasElement, userEvent }) => {
		const heading = canvas.getByRole("heading", { name: "Join link" });

		canvas.getByRole("button", { name: "Create join link for Team Wayfinding" }).focus();
		await userEvent.keyboard("{Enter}");
		await expectPendingKeepsFocus(canvasElement, "Create join link for Team Wayfinding");
		await waitFor(async () => expect(heading).toHaveFocus());
		endStandInRequests();
		const revoke = await canvas.findByRole("button", { name: "Revoke link of Team Wayfinding" });
		await expect(heading).toHaveFocus();

		await openConfirmByKeyboard(revoke, "Revoke the join link for Team Wayfinding?");
		await userEvent.tab();
		await userEvent.keyboard("{Enter}");
		await waitFor(async () => expect(revoke).toHaveFocus());
		await expectPendingKeepsFocus(canvasElement, "Revoke link of Team Wayfinding");
		await waitFor(async () => expect(heading).toHaveFocus());
		endStandInRequests();
		await canvas.findByRole("button", { name: "Create join link for Team Wayfinding" });
		await expect(heading).toHaveFocus();
	},
});

/** At 320 px the buttons wrap under the link, and the page does not scroll sideways. */
export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
