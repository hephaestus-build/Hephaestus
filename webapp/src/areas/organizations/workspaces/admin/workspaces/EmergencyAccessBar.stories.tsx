import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";
import { EmergencyAccessBar } from "./EmergencyAccessBar";

const meta = preview.meta({
	component: EmergencyAccessBar,
	args: {
		organizationName: "North College",
		workspaceName: "Research",
		expiresAt: new Date("2027-01-01T14:30:00Z"),
		pending: false,
		onEnd: fn(),
	},
});
export const Active = meta.story({
	play: async ({ canvas, args }) => {
		await expect(canvas.getByText("North College · Research")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "End emergency access" }));
		await expect(args.onEnd).toHaveBeenCalledOnce();
	},
});
export const Ending = meta.story({ args: { pending: true } });
export const Refused = meta.story({
	args: { error: "Confirm access with a passkey and try again." },
});
