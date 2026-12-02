import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { expectGenuinelyDisabled } from "@/test/controls";

import { TablePagination } from "./TablePagination";

const meta = preview.meta({
	component: TablePagination,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: { page: 0, totalPages: 5, onPageChange: fn() },
});

export const Default = meta.story({
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Go to next page" }));
		await expect(args.onPageChange).toHaveBeenCalledWith(1);
	},
});

export const Windowed = meta.story({
	args: { page: 7, totalPages: 20 },
});

export const SinglePage = meta.story({
	args: { totalPages: 1 },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("navigation")).toBeNull();
	},
});

export const BoundaryControls = meta.story({
	play: async ({ canvas }) => {
		await expectGenuinelyDisabled(canvas.getByRole("button", { name: "Go to previous page" }));
		await expect(canvas.getByRole("button", { name: "Go to next page" })).toBeEnabled();
	},
});

export const LinkNavigation = meta.story({
	render: () => (
		<TablePagination
			page={1}
			totalPages={3}
			renderPageLink={(page, props) => <a {...props} href={`?status=FAILED&page=${page}`} />}
		/>
	),
	play: async ({ canvas }) => {
		const next = canvas.getByRole("link", { name: "Go to next page" });
		await expect(next).toHaveAttribute("href", "?status=FAILED&page=2");
		await expect(canvas.getByRole("link", { name: "Go to page 2" })).toHaveAttribute(
			"aria-current",
			"page",
		);
	},
});
