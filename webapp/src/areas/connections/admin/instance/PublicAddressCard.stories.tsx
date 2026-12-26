import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { PublicAddress } from "@/api/types.gen";
import { ApplyAlertUpdate, expectAlertUpdate } from "@/stories/alert-update";
import { hoursBefore } from "@/stories/story-clock";

import { PublicAddressCard, type PublicAddressCardState } from "./PublicAddressCard";

const ALLOWED: PublicAddress = {
	configuredAddress: "https://hephaestus.example.org",
	storedAddress: "https://hephaestus.example.org",
	state: "ALLOWED",
	etag: '"7"',
};

const NEW_ADDRESS: PublicAddress = {
	...ALLOWED,
	storedAddress: "https://old.example.org",
	state: "ADDRESS_CHANGED",
};

const HELD: PublicAddress = { ...ALLOWED, confirmedAt: hoursBefore(26), state: "HELD" };

function ready(address: PublicAddress): Extract<PublicAddressCardState, { status: "ready" }> {
	return { status: "ready", address };
}

const meta = preview.meta({
	component: PublicAddressCard,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { state: ready(ALLOWED), pending: false, onConfirm: fn() },
});

const MOVED = "This server moved here…";
const RESUME = "Allow changes again…";
const HOLD = "Hold changes again…";
const WAITS = "Until you allow changes:";

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

export const Failed = meta.story({
	args: {
		state: { status: "error", error: new Error("Network down"), pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load the public address")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry (public address)" })).toBeVisible();
	},
});

/** The data belongs to this server: nothing waits, and the one offered change is a hold. */
export const Allowed = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Changes are on")).toBeVisible();
		await expect(canvas.getAllByText("https://hephaestus.example.org")).toHaveLength(2);
		await expect(canvas.queryByText(WAITS)).toBeNull();
		await expect(canvas.getByRole("button", { name: HOLD })).toBeVisible();
	},
});

/** The data of another server: both addresses, what waits, and the confirmation of the move. */
export const NewAddress = meta.story({
	args: { state: ready(NEW_ADDRESS) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("https://hephaestus.example.org")).toBeVisible();
		await expect(canvas.getByText("https://old.example.org")).toBeVisible();
		await expect(canvas.getByText(WAITS)).toBeVisible();
		await expect(canvas.getByRole("button", { name: MOVED })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: HOLD })).toBeNull();
	},
});

/** At 320px the addresses stack, and a long one breaks instead of scrolling the page. */
export const NewAddressNarrow = meta.story({
	args: {
		state: ready({
			...NEW_ADDRESS,
			storedAddress:
				"https://hephaestus-staging.department-of-software-engineering.example.org:8443",
		}),
	},
	globals: { theme: "dark", viewport: { value: "reflow" } },
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByRole("button", { name: MOVED })).toBeVisible();
		await expect(canvasElement.scrollWidth).toBeLessThanOrEqual(canvasElement.clientWidth);
	},
});

/** The recovery run holds a backup that names no address, so the old one is unknown. */
export const HeldAfterARestore = meta.story({
	args: { state: ready({ ...HELD, storedAddress: undefined, confirmedAt: undefined }) },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("Changes are held")).toBeVisible();
		await expect(canvas.getByText("Unknown")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: MOVED }));
		const dialog = await screen.findByRole("alertdialog", { name: "Did this server move here?" });
		await expect(dialog).toHaveTextContent("only when no other server runs with this data");
		await userEvent.click(within(dialog).getByRole("button", { name: "Cancel" }));
		await expect(args.onConfirm).not.toHaveBeenCalled();
	},
});

/** After an update, until the first webhook check. It stays when no webhook is left at a provider. */
export const AddressUnknown = meta.story({
	args: {
		state: ready({ ...ALLOWED, storedAddress: undefined, state: "ADDRESS_UNKNOWN" }),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No address stored")).toBeVisible();
		await expect(canvas.getByText(/still shows after 10 minutes, confirm/u)).toBeVisible();
		await expect(canvas.getByRole("button", { name: MOVED })).toBeVisible();
	},
});

/** An admin held the changes of a server that did not move: the same confirmation, without a move. */
export const Held = meta.story({
	args: { state: ready(HELD) },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText(WAITS)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: MOVED })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: RESUME }));
		const dialog = await screen.findByRole("alertdialog", { name: "Allow changes again?" });
		await userEvent.click(within(dialog).getByRole("button", { name: "Allow changes" }));
		await expect(args.onConfirm).toHaveBeenCalledWith({
			action: "resume",
			address: "https://hephaestus.example.org",
			etag: '"7"',
		});
	},
});

/** The dialog names the server that must not run, and sends the address and revision exactly as read. */
export const ConfirmTheMove = meta.story({
	args: { state: ready(NEW_ADDRESS) },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: MOVED }));
		const dialog = await screen.findByRole("alertdialog", { name: "Did this server move here?" });
		await expect(dialog).toHaveTextContent(
			"Confirm only when the server at https://old.example.org no longer runs. Hephaestus then replaces webhooks and tokens that it still uses.",
		);
		await expect(args.onConfirm).not.toHaveBeenCalled();
		await userEvent.click(within(dialog).getByRole("button", { name: "Confirm the move" }));
		await expect(args.onConfirm).toHaveBeenCalledOnce();
		await expect(args.onConfirm).toHaveBeenCalledWith({
			action: "move",
			address: "https://hephaestus.example.org",
			etag: '"7"',
			oldAddress: "https://old.example.org",
		});
	},
});

export const ConfirmTheHold = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: HOLD }));
		const dialog = await screen.findByRole("alertdialog", { name: "Hold changes again?" });
		await expect(dialog).toHaveTextContent("A change that already started can still finish.");
		await userEvent.click(within(dialog).getByRole("button", { name: "Hold changes" }));
		await expect(args.onConfirm).toHaveBeenCalledWith({ action: "hold" });
	},
});

export const Saving = meta.story({
	args: { state: ready(NEW_ADDRESS), pending: true },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Saving…" }));
		await expect(screen.queryByRole("alertdialog")).toBeNull();
	},
});

/** The answer of the confirmation reaches the card as its new state and one announced message. */
export const Confirmed = meta.story({
	args: { state: ready(NEW_ADDRESS) },
	render: (args) => (
		<ApplyAlertUpdate>
			{(updated) => (
				<PublicAddressCard
					{...args}
					state={updated ? ready({ ...ALLOWED, confirmedAt: hoursBefore(0) }) : args.state}
					outcome={updated ? { status: "confirmed" } : undefined}
				/>
			)}
		</ApplyAlertUpdate>
	),
	play: async ({ canvas, userEvent }) => {
		await expectAlertUpdate(canvas, "Changes are allowed", async () =>
			userEvent.click(canvas.getByRole("button", { name: "Apply update" })),
		);
		await expect(canvas.getByText(/Confirmed/u)).toBeVisible();
		await expect(canvas.getByRole("button", { name: HOLD })).toBeVisible();
	},
});

export const HeldAgain = meta.story({
	args: { state: ready(HELD), outcome: { status: "held" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("New hold started")).toBeVisible();
		await expect(canvas.getByText("What was already sent is not undone.")).toBeVisible();
	},
});

/** Another admin held changes after this one allowed them: the later read removes the success message. */
export const SuccessOutdated = meta.story({
	args: { state: ready(HELD), outcome: { status: "confirmed" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Changes are held")).toBeVisible();
		await expect(canvas.queryByText("Changes are allowed")).toBeNull();
	},
});

/** Another admin allowed changes after this one held them. */
export const HoldOutdated = meta.story({
	args: { state: ready(ALLOWED), outcome: { status: "held" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Changes are on")).toBeVisible();
		await expect(canvas.queryByText("New hold started")).toBeNull();
	},
});

/**
 * The answers 409 and 412: the address or the hold changed after the read. The route has read them again. An
 * earlier confirmation whose answer was lost gives 412 too, so the message claims no result.
 */
export const SettingsChanged = meta.story({
	args: { state: ready(NEW_ADDRESS), outcome: { status: "changed" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The public address settings changed")).toBeVisible();
		await expect(
			canvas.getByText("Check the state and both addresses before you decide."),
		).toBeVisible();
	},
});

/** The answer 503: the change could not be recorded, so nothing changed. */
export const TryAgainLater = meta.story({
	args: { outcome: { status: "unavailable", action: "hold" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No new hold started")).toBeVisible();
		await expect(canvas.getByRole("button", { name: HOLD })).toBeVisible();
	},
});

/** A failed refresh keeps the last answer, says so, and offers Retry. */
export const RefreshFailed = meta.story({
	args: {
		state: {
			...ready(NEW_ADDRESS),
			refreshFailure: { error: { status: 503 }, onRetry: fn(), pending: false },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This address may be out of date")).toBeVisible();
		await expect(canvas.getByText("https://old.example.org")).toBeVisible();
	},
});
