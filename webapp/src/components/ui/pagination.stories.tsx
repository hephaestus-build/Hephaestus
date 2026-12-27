import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";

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
	subcomponents: {
		PaginationEllipsis,
		PaginationItem,
		PaginationLink,
		PaginationList,
		PaginationNext,
		PaginationPrevious,
	},
	parameters: { controls: { include: ["siblings", "boundaries", "disabled"] }, layout: "padded" },
	argTypes: {
		siblings: { control: { type: "range", min: 0, max: 2, step: 1 } },
		boundaries: { control: { type: "range", min: 0, max: 2, step: 1 } },
	},
	args: { siblings: 1, boundaries: 1, disabled: false, pageCount: 10, onPageChange: fn() },
});

/** Next moves the current-page marker and reports which step made the change. */
export const Default = meta.story({
	parameters: { controls: { include: ["pageCount", "siblings", "boundaries", "disabled"] } },
	argTypes: { pageCount: { control: { type: "range", min: 2, max: 50, step: 1 } } },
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
		for (const button of canvas.getAllByRole("button")) {
			// Safari's default Tab order skips a button without the attribute.
			await expect(button).toHaveAttribute("tabindex", "0");
		}
		const previous = canvas.getByRole("button", { name: "Go to previous page" });
		await expect(previous).toHaveAttribute("aria-disabled", "true");
		previous.focus();
		await expect(previous).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onPageChange).not.toHaveBeenCalled();
	},
});

/** Next stays focusable when a reader reaches the end. */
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

async function expectCenteredArrow(step: HTMLElement) {
	const icon = step.querySelector("svg");
	if (!icon) {
		throw new Error("Missing pagination arrow");
	}
	const buttonBox = step.getBoundingClientRect();
	const iconBox = icon.getBoundingClientRect();
	await expect(iconBox.left + iconBox.width / 2).toBeCloseTo(buttonBox.left + buttonBox.width / 2);
	await expect(iconBox.top + iconBox.height / 2).toBeCloseTo(buttonBox.top + buttonBox.height / 2);
}

/** At 320 px both arrows stay centered and on the same row as a full range of pages. */
export const Narrow = meta.story({
	parameters: { controls: { include: ["disabled"] } },
	args: { pageCount: 30, defaultPage: 15 },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Next")).not.toBeVisible();
		const previous = canvas.getByRole("button", { name: "Go to previous page" });
		const next = canvas.getByRole("button", { name: "Go to next page" });
		await expectCenteredArrow(previous);
		await expectCenteredArrow(next);
		await expect(next.getBoundingClientRect().top).toBe(previous.getBoundingClientRect().top);
	},
});

/** In a narrow column the steps share one row with the pages, even on a wide screen. */
export const NarrowColumn = meta.story({
	parameters: { controls: { include: ["disabled"] } },
	args: { pageCount: 3, defaultPage: 2 },
	decorators: [
		(Story) => (
			<div className="w-full max-w-52">
				<Story />
			</div>
		),
	],
	play: async ({ canvas }) => {
		const previous = canvas.getByRole("button", { name: "Go to previous page" });
		const next = canvas.getByRole("button", { name: "Go to next page" });
		await expect(canvas.getByText("Next")).not.toBeVisible();
		await expect(next.getBoundingClientRect().top).toBe(previous.getBoundingClientRect().top);
	},
});

/** While results refresh the page buttons keep their names and block activation. */
export const Disabled = meta.story({
	args: { disabled: true, defaultPage: 2 },
	play: async ({ canvas, userEvent, args }) => {
		const page = canvas.getByRole("button", { name: "Go to page 3" });
		await expect(page).toHaveAttribute("aria-disabled", "true");
		page.focus();
		await expect(page).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onPageChange).not.toHaveBeenCalled();
		await expect(canvas.getByRole("button", { name: "Go to page 2" })).toHaveAttribute(
			"aria-current",
			"page",
		);
	},
});

/** In a right-to-left list Next still advances the page number. */
export const RightToLeft = meta.story({
	args: { dir: "rtl", pageCount: 3, defaultPage: 2 },
	decorators: NarrowColumn.input.decorators,
	globals: { theme: "dark" },
	play: async ({ canvas, userEvent }) => {
		const previous = canvas.getByRole("button", { name: "Go to previous page" });
		const next = canvas.getByRole("button", { name: "Go to next page" });
		await expectCenteredArrow(previous);
		await expectCenteredArrow(next);
		await expect(previous.getBoundingClientRect().left).toBeGreaterThan(
			next.getBoundingClientRect().left,
		);
		await userEvent.click(next);
		await expect(canvas.getByRole("button", { name: "Go to page 3" })).toHaveAttribute(
			"aria-current",
			"page",
		);
	},
});

/** Moving across the range keeps focus on the chosen page and the remaining gap in place. */
export const Windowed = meta.story({
	args: { defaultPage: 8, pageCount: 20 },
	globals: { viewport: { value: "reflow" } },
	play: async ({ args, canvas, canvasElement, userEvent }) => {
		/** A step at its end says it is disabled, does nothing, and keeps focus (UI SDK's contract). */
		async function expectEndStep(step: HTMLElement) {
			await expect(step).toHaveAttribute("aria-disabled", "true");
			step.focus();
			await expect(step).toHaveFocus();
			await userEvent.keyboard("{Enter}");
		}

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
		await expect(args.onPageChange).toHaveBeenLastCalledWith(
			20,
			expect.objectContaining({ reason: "item-press" }),
		);
		await expectNoPageOverflow();
	},
});

export const SinglePage = meta.story({
	args: { pageCount: 1, onPageChange: fn() },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("navigation")).toBeNull();
	},
});

const href = (targetPage: number) => `?status=FAILED&page=${targetPage}`;

export const LinkNavigation = meta.story({
	args: {
		page: 2,
		pageCount: 3,
		getHref: (page: number) => href(page - 1),
		renderLink: (props, { page }) => <a {...props} data-destination={page} />,
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		const previous = canvas.getByRole("link", { name: "Go to previous page" });
		const first = canvas.getByRole("link", { name: "Go to page 1" });
		const current = canvas.getByRole("link", { name: "Go to page 2" });
		const last = canvas.getByRole("link", { name: "Go to page 3" });
		const next = canvas.getByRole("link", { name: "Go to next page" });
		await expect(previous).toHaveAttribute("href", href(0));
		await expect(first).toHaveAttribute("href", href(0));
		await expect(current).toHaveAttribute("data-destination", "2");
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
		page: 1,
		pageCount: 3,
		getHref: (page: number) => href(page - 1),
		renderLink: (props, { page }) => <a {...props} data-destination={page} />,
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

/** A refresh disables the links as well as both steps. */
export const DisabledLinks = meta.story({
	args: { ...LinkNavigation.input.args, disabled: true },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("link")).toHaveLength(5);
		for (const name of ["page 1", "page 2", "page 3", "next page", "previous page"]) {
			const control = canvas.getByRole("link", { name: `Go to ${name}` });
			await expect(control.tabIndex).toBe(-1);
			await expect(control).not.toHaveAttribute("href");
			await expect(control).toHaveAttribute("aria-disabled", "true");
		}
	},
});
