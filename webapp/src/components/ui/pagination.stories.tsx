import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import {
	Pagination,
	PaginationEllipsis,
	PaginationItem,
	PaginationLink,
	PaginationList,
	PaginationNext,
	PaginationPrevious,
} from "./pagination";

const meta = preview.meta({
	component: Pagination,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: { pageCount: 10, onPageChange: fn() },
	render: (args) => (
		<Pagination {...args}>
			<PaginationList>
				{({ items }) => (
					<>
						<PaginationItem>
							<PaginationPrevious />
						</PaginationItem>
						{items.map((item) => (
							<PaginationItem key={item}>
								{typeof item === "number" ? <PaginationLink page={item} /> : <PaginationEllipsis />}
							</PaginationItem>
						))}
						<PaginationItem>
							<PaginationNext />
						</PaginationItem>
					</>
				)}
			</PaginationList>
		</Pagination>
	),
});

/** The current page wears `Button`'s outline look, every other page the ghost look. */
export const Default = meta.story({
	args: { defaultPage: 1 },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("navigation", { name: "pagination" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Go to page 1" })).toHaveAttribute(
			"aria-current",
			"page",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Go to next page" }));
		await expect(args.onPageChange).toHaveBeenLastCalledWith(
			2,
			expect.objectContaining({ reason: "next-press" }),
		);
		await expect(canvas.getByRole("button", { name: "Go to page 2" })).toHaveAttribute(
			"aria-current",
			"page",
		);
	},
});

/** The range keeps its length as it moves, and a gap of one page shows that page. */
export const Ellipsis = meta.story({
	args: { pageCount: 20, defaultPage: 10 },
	play: async ({ canvas, canvasElement }) => {
		await expect(canvasElement.querySelectorAll('[data-slot="pagination-ellipsis"]')).toHaveLength(
			2,
		);
		await expect(canvasElement.querySelector('[data-slot="pagination-ellipsis"]')).toHaveAttribute(
			"aria-hidden",
			"true",
		);
		await expect(canvas.getAllByRole("listitem")).toHaveLength(9);
	},
});

/** A step at its end keeps focus, says it is disabled, and does nothing. */
export const FirstPage = meta.story({
	args: { defaultPage: 1 },
	play: async ({ args, canvas, userEvent }) => {
		const previous = canvas.getByRole("button", { name: "Go to previous page" });
		await expect(previous).toHaveAttribute("aria-disabled", "true");
		previous.focus();
		await expect(previous).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onPageChange).not.toHaveBeenCalled();
	},
});

export const LastPage = meta.story({
	args: { defaultPage: 10 },
	play: async ({ args, canvas, userEvent }) => {
		const next = canvas.getByRole("button", { name: "Go to next page" });
		await expect(next).toHaveAttribute("aria-disabled", "true");
		next.focus();
		await expect(next).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onPageChange).not.toHaveBeenCalled();
	},
});

/** With `getHref`, pages and steps are links, and a step at its end loses its `href`. */
export const Links = meta.story({
	args: { defaultPage: 10, getHref: (page: number) => `?page=${page}` },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Go to page 9" })).toHaveAttribute(
			"href",
			"?page=9",
		);
		await expect(canvas.getByRole("link", { name: "Go to previous page" })).toHaveAttribute(
			"href",
			"?page=9",
		);
		await expect(canvas.getByLabelText("Go to next page")).not.toHaveAttribute("href");
		await expect(canvas.getByLabelText("Go to next page")).toHaveAttribute("aria-disabled", "true");
	},
});

export const Narrow = meta.story({
	args: { pageCount: 30, defaultPage: 15 },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Next")).not.toBeVisible();
		await expect(canvas.getByRole("button", { name: "Go to next page" })).toBeVisible();
	},
});
