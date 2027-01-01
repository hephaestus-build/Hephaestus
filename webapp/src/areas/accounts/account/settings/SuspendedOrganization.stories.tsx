import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { SuspendedOrganization } from "./SuspendedOrganization";

const dataExport = {
	state: "idle" as const,
	downloading: false,
	onRequest: fn(),
	onDownload: fn(),
	delivered: { status: "ready" as const, items: [] },
	onDownloadDelivered: fn(),
};
const meta = preview.meta({
	component: SuspendedOrganization,
	args: {
		dataExport,
		deletion: {
			available: true,
			deleting: false,
			solelyOwned: { status: "suspended" },
			onDelete: fn(),
			confirmation: {
				open: false,
				onOpenChange: fn(),
				onSignIn: fn(),
				state: { status: "ready", providers: [] },
			},
		},
		onSignOut: fn(),
	},
});
export const Suspended = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Export data" }));
		await expect(args.dataExport.onRequest).toHaveBeenCalledOnce();
		await userEvent.click(canvas.getByRole("button", { name: "Sign out" }));
		await expect(args.onSignOut).toHaveBeenCalledOnce();
	},
});
export const Requesting = meta.story({
	args: { dataExport: { ...dataExport, state: "requesting" } },
});
export const LoadingDeliveries = meta.story({
	args: { dataExport: { ...dataExport, delivered: { status: "loading" } } },
});
export const Failed = meta.story({
	args: {
		dataExport: {
			...dataExport,
			delivered: {
				status: "error",
				onRetry: fn(),
			},
		},
	},
});
