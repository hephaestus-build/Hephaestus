import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";
import { expectGenuinelyDisabled } from "@/test/controls";

import { TablePagination } from "./TablePagination";

const meta = preview.meta({
	component: TablePagination,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: { page: 0, totalPages: 5 },
});

export const Default = meta.story({
	args: { onPageChange: fn() },
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Go to next page" }));
		await expect(args.onPageChange).toHaveBeenCalledWith(1);
	},
});

export const Windowed = meta.story({
	args: { page: 7, totalPages: 20, onPageChange: fn() },
	globals: { viewport: { value: "reflow" } },
	render: ({ page, totalPages, className, onPageChange }) => (
		<Stateful initial={page}>
			{(currentPage, setPage) => (
				<TablePagination
					page={currentPage}
					totalPages={totalPages}
					className={className}
					onPageChange={(next) => {
						onPageChange?.(next);
						setPage(next);
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ args, canvas, canvasElement }) => {
		const gaps = () => canvasElement.querySelectorAll('[data-slot="pagination-ellipsis"]');
		const first = canvas.getByRole("button", { name: "Go to page 1" });
		const last = canvas.getByRole("button", { name: "Go to page 20" });
		const [start, end] = gaps();
		await expect(gaps()).toHaveLength(2);
		await expect(canvas.getAllByRole("listitem")).toHaveLength(9);
		await expect(canvas.getByRole("button", { name: "Go to page 8" })).toHaveAttribute(
			"aria-current",
			"page",
		);
		await expectNoPageOverflow();

		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "Go to previous page" })).toHaveFocus();
		await userEvent.tab();
		await expect(first).toHaveFocus();
		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "Go to page 7" })).toHaveFocus();
		await userEvent.tab({ shift: true });
		await userEvent.keyboard("{Enter}");
		await expect(first).toHaveFocus();
		await expect(first).toHaveAttribute("aria-current", "page");
		await expect(canvas.getAllByRole("listitem")).toHaveLength(9);
		await expect(gaps()).toHaveLength(1);
		await expect(gaps()[0]).toBe(end);
		await expectGenuinelyDisabled(canvas.getByRole("button", { name: "Go to previous page" }));
		await expectNoPageOverflow();

		await userEvent.click(canvas.getByRole("button", { name: "Go to page 5" }));
		const [newStart, sameEnd] = gaps();
		await expect(gaps()).toHaveLength(2);
		await expect(newStart).not.toBe(start);
		await expect(sameEnd).toBe(end);
		await userEvent.click(last);
		await expect(last).toHaveAttribute("aria-current", "page");
		await expect(canvas.getAllByRole("listitem")).toHaveLength(9);
		await expect(gaps()).toHaveLength(1);
		await expect(gaps()[0]).toBe(newStart);
		await expectGenuinelyDisabled(canvas.getByRole("button", { name: "Go to next page" }));
		await expect(args.onPageChange).toHaveBeenLastCalledWith(19);
		await expectNoPageOverflow();
	},
});

export const SinglePage = meta.story({
	args: { totalPages: 1, onPageChange: fn() },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("navigation")).toBeNull();
	},
});

export const BoundaryControls = meta.story({
	args: { onPageChange: fn() },
	play: async ({ canvas }) => {
		await expectGenuinelyDisabled(canvas.getByRole("button", { name: "Go to previous page" }));
		await expect(canvas.getByRole("button", { name: "Go to next page" })).toBeEnabled();
	},
});

export const LinkNavigation = meta.story({
	args: {
		page: 1,
		totalPages: 3,
		renderPageLink: (targetPage, props) => (
			<a {...props} href={`?status=FAILED&page=${targetPage}`} />
		),
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const previous = canvas.getByRole("link", { name: "Go to previous page" });
		const first = canvas.getByRole("link", { name: "Go to page 1" });
		const current = canvas.getByRole("link", { name: "Go to page 2" });
		const last = canvas.getByRole("link", { name: "Go to page 3" });
		const next = canvas.getByRole("link", { name: "Go to next page" });
		await expect(first).toHaveAttribute("href", "?status=FAILED&page=0");
		await expect(current).toHaveAttribute("href", "?status=FAILED&page=1");
		await expect(current).toHaveAttribute("aria-current", "page");
		await expect(last).toHaveAttribute("href", "?status=FAILED&page=2");
		await expect(next).toHaveAttribute("href", "?status=FAILED&page=2");
		for (const link of [previous, first, current, last, next]) {
			await userEvent.tab();
			await expect(link).toHaveFocus();
		}
		await expectNoPageOverflow();
	},
});
