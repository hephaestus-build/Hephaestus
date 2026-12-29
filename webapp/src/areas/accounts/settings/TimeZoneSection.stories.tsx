import { expect, fn, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { TIME_ZONES } from "@/lib/dates";

import { TimeZoneSection } from "./TimeZoneSection";

const onChangeTimeZone = fn();

const meta = preview.meta({
	component: TimeZoneSection,
	parameters: { layout: "padded" },
	args: {
		timeZone: "Europe/Berlin",
		suggestedTimeZone: "Europe/Berlin",
		zones: TIME_ZONES,
		onChangeTimeZone,
	},
	decorators: [
		(Story) => (
			<div className="max-w-3xl">
				<Story />
			</div>
		),
	],
});

/** A saved zone; the developer can pick another. */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		const zone = canvas.getByRole("combobox", { name: "Time zone" });
		await expect(zone).toHaveTextContent("Europe/Berlin");
		const label = canvas.getByText("Time zone", { selector: "label" });
		await expect(zone.getBoundingClientRect().left).toBeGreaterThan(
			label.getBoundingClientRect().right,
		);
		await userEvent.click(canvas.getByRole("combobox", { name: "Time zone" }));
		const body = within(canvas.getByRole("combobox", { name: "Time zone" }).ownerDocument.body);
		await userEvent.click(await body.findByRole("option", { name: "Asia/Tokyo (GMT+9)" }));
		await expect(onChangeTimeZone).toHaveBeenCalledWith("Asia/Tokyo");
		// Picking a zone closes the list. The play waits for it to unmount, so axe checks the closed
		// combobox and not a list mid-exit.
		await waitFor(async () => expect(body.queryByRole("listbox")).toBeNull());
	},
});

/** No zone is saved: UTC applies, and the browser's zone is offered. Nothing is saved until a click. */
export const NoZoneSaved = meta.story({
	args: { timeZone: undefined, suggestedTimeZone: "America/New_York" },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("combobox", { name: "Time zone" })).toHaveTextContent("UTC");
		const use = canvas.getByRole("button", { name: "Use America/New York" });
		await expect(use).toHaveAttribute(
			"data-agent-confirm",
			"Saves America/New York as your time zone.",
		);
		await userEvent.click(use);
		await expect(onChangeTimeZone).toHaveBeenCalledWith("America/New_York");
	},
});

export const Loading = meta.story({
	args: { loading: true },
});

export const Saving = meta.story({
	args: { pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("combobox", { name: "Time zone" })).toBeDisabled();
	},
});

export const SaveFailed = meta.story({
	args: { saveFailed: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not save your time zone.");
	},
});
