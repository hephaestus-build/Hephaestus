import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import { TablePagination } from "./TablePagination";

/** A step at its end says it is disabled, does nothing, and keeps focus (UI SDK's contract). */
async function expectEndStep(step: HTMLElement) {
	await expect(step).toHaveAttribute("aria-disabled", "true");
	step.focus();
	await expect(step).toHaveFocus();
	await userEvent.keyboard("{Enter}");
}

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
		await expectEndStep(canvas.getByRole("button", { name: "Go to previous page" }));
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
		await expectEndStep(canvas.getByRole("button", { name: "Go to next page" }));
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

export const FirstPage = meta.story({
	args: { onPageChange: fn() },
	play: async ({ args, canvas }) => {
		const previous = canvas.getByRole("button", { name: "Go to previous page" });
		await expectEndStep(previous);
		await expect(args.onPageChange).not.toHaveBeenCalled();
		await expect(canvas.getByRole("button", { name: "Go to page 1" })).toHaveAttribute(
			"aria-current",
			"page",
		);
		await expect(canvas.getByRole("button", { name: "Go to next page" })).not.toHaveAttribute(
			"aria-disabled",
		);
		// Safari's default Tab order skips a button without a tabindex, as `Button` documents.
		for (const control of canvas.getAllByRole("button")) {
			await expect(control).toHaveAttribute("tabindex", "0");
		}
	},
});

export const LastPage = meta.story({
	args: { page: 4, onPageChange: fn() },
	play: async ({ args, canvas }) => {
		const next = canvas.getByRole("button", { name: "Go to next page" });
		await expectEndStep(next);
		await expect(args.onPageChange).not.toHaveBeenCalled();
		await expect(canvas.getByRole("button", { name: "Go to page 5" })).toHaveAttribute(
			"aria-current",
			"page",
		);
		await expect(canvas.getByRole("button", { name: "Go to previous page" })).not.toHaveAttribute(
			"aria-disabled",
		);
	},
});

/** At 320 px the steps keep only their chevrons, and the list wraps instead of scrolling the page. */
export const Narrow = meta.story({
	args: { page: 9, totalPages: 30, onPageChange: fn() },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Previous")).not.toBeVisible();
		await expect(canvas.getByRole("button", { name: "Go to previous page" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Go to next page" })).toBeVisible();
		await expectNoPageOverflow();
	},
});

const href = (targetPage: number) => `?status=FAILED&page=${targetPage}`;

export const LinkNavigation = meta.story({
	args: {
		page: 1,
		totalPages: 3,
		renderPageLink: (targetPage, props) => <a {...props} href={href(targetPage)} />,
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const previous = canvas.getByRole("link", { name: "Go to previous page" });
		const first = canvas.getByRole("link", { name: "Go to page 1" });
		const current = canvas.getByRole("link", { name: "Go to page 2" });
		const last = canvas.getByRole("link", { name: "Go to page 3" });
		const next = canvas.getByRole("link", { name: "Go to next page" });
		await expect(previous).toHaveAttribute("href", href(0));
		await expect(first).toHaveAttribute("href", href(0));
		await expect(current).toHaveAttribute("href", href(1));
		await expect(current).toHaveAttribute("aria-current", "page");
		await expect(last).toHaveAttribute("href", href(2));
		await expect(next).toHaveAttribute("href", href(2));
		for (const link of [previous, first, current, last, next]) {
			await userEvent.tab();
			await expect(link).toHaveFocus();
		}
		await expectNoPageOverflow();
	},
});

/** An end step in link mode is a link with no `href` that says it is disabled, not a live link. */
export const LinkAtFirstPage = meta.story({
	args: {
		page: 0,
		totalPages: 3,
		renderPageLink: (targetPage, props) => <a {...props} href={href(targetPage)} />,
	},
	play: async ({ canvas }) => {
		const previous = canvas.getByLabelText("Go to previous page");
		await expect(previous).toHaveAttribute("aria-disabled", "true");
		await expect(previous).not.toHaveAttribute("href");
		await expect(previous).toHaveAttribute("tabindex", "-1");
		await expect(canvas.getByRole("link", { name: "Go to next page" })).toHaveAttribute(
			"href",
			href(1),
		);
	},
});
