import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";
import { OrganizationChange } from "./OrganizationChange";

const organization = {
	id: 2,
	name: "North College",
	host: "north.example.org",
	state: "ACTIVE",
	first: false,
	version: 4,
} as const;
const meta = preview.meta({
	component: OrganizationChange,
	args: {
		organization,
		action: "RENAME",
		pending: false,
		onCancel: fn(),
		onChange: fn(),
	},
});
export const Saving = meta.story({ args: { pending: true } });
export const Refused = meta.story({
	args: { error: "The organization changed. Reload the page and try again." },
});
export const Rename = meta.story({
	play: async ({ canvas, args }) => {
		await userEvent.clear(canvas.getByLabelText("Name"));
		await userEvent.type(canvas.getByLabelText("Name"), "South College");
		await userEvent.click(canvas.getByRole("button", { name: "Rename" }));
		await expect(args.onChange).toHaveBeenCalledWith({
			version: 4,
			action: "RENAME",
			name: "South College",
		});
	},
});
export const ChangeAddress = meta.story({
	args: { action: "CHANGE_HOST" },
	play: async ({ canvas, args }) => {
		await expect(canvas.getByText(/passkeys and recovery codes/iu)).toBeVisible();
		const change = canvas.getByRole("button", { name: "Change address" });
		await expect(change).toBeDisabled();
		const host = canvas.getByLabelText("New host name");
		await userEvent.clear(host);
		await userEvent.type(host, "College.example.org");
		await userEvent.click(change);
		await expect(args.onChange).toHaveBeenCalledWith({
			version: 4,
			action: "CHANGE_HOST",
			host: "college.example.org",
		});
	},
});
export const AddressRefused = meta.story({
	args: { action: "CHANGE_HOST", error: "Another organization already uses this address." },
});
export const Suspend = meta.story({ args: { action: "SUSPEND" } });
export const Resume = meta.story({
	args: { action: "RESUME", organization: { ...organization, state: "SUSPENDED" } },
});
export const Erase = meta.story({
	args: { action: "REQUEST_ERASURE", organization: { ...organization, state: "SUSPENDED" } },
});
export const CancelErasure = meta.story({
	args: {
		action: "CANCEL_ERASURE",
		organization: {
			...organization,
			state: "ERASING",
			eraseAfter: new Date("2027-01-31T12:00:00Z"),
		},
	},
});
