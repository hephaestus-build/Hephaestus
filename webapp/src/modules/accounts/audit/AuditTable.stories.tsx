import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { TableCell } from "@/components/ui/table";
import { expectNoPageOverflow } from "@/stories/reflow";
import { AuditTable } from "./AuditTable";

/** Both change logs use the same request states. The event and settings tables supply the record columns and detail sheet. */
const meta = preview.meta({
	component: AuditTable,
	parameters: { layout: "padded", controls: { include: ["log"] } },
	argTypes: { log: { control: "inline-radio", options: ["events", "changes"] } },
	args: {
		log: "events",
		columns: { Event: "w-32" },
		renderEntry: (entry) => ({ label: String(entry.id), cells: <TableCell>{entry.id}</TableCell> }),
		renderDetails: () => null,
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		await expect(canvas.getByRole("table")).toHaveAttribute("aria-busy", "true");
		await expect(canvas.getAllByRole("columnheader").map((cell) => cell.textContent)).toEqual([
			"Time",
			"Event",
			"Details",
		]);
	},
});

export const RetryInProgress = meta.story({
	args: { state: { status: "error", error: { status: 503 }, pending: true, onRetry: fn() } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.tab();
		const retry = canvas.getByRole("button", { name: "Retrying…" });
		await expect(retry).toHaveFocus();
		await expect(retry).toHaveAttribute("aria-disabled", "true");
		await expect(canvas.queryByRole("table")).toBeNull();
	},
});
