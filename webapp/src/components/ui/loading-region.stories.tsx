import { expect, waitFor } from "storybook/test";
import preview from "#.storybook/preview";
import { Skeleton } from "@/components/ui/skeleton";
import { LoadingRegion } from "./loading-region";

const meta = preview.meta({
	component: LoadingRegion,
	args: {
		label: "Loading documents…",
		children: (
			<div className="grid gap-3">
				<Skeleton className="h-5 w-48 max-w-full" />
				<Skeleton className="h-20 w-full" />
			</div>
		),
	},
});

export const Default = meta.story({
	play: async ({ canvas, canvasElement }) => {
		const status = canvas.getByRole("status");
		await expect(status.closest('[aria-busy="true"]')).toBeNull();
		await waitFor(async () => expect(status).toHaveTextContent("Loading documents…"));
		await expect(
			canvasElement.querySelector('[data-slot="skeleton"]')?.closest('[aria-hidden="true"]'),
		).toHaveAttribute("aria-busy", "true");
	},
});

export const NarrowDark = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });

export const NamedSection = meta.story({
	args: { role: "region" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("region", { name: "Loading documents…", busy: true }),
		).toBeVisible();
		await expect(canvas.getByRole("status").closest("[aria-busy]")).toBeNull();
	},
});
