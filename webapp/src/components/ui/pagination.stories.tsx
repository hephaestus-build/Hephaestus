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
	subcomponents: {
		PaginationEllipsis,
		PaginationItem,
		PaginationLink,
		PaginationList,
		PaginationNext,
		PaginationPrevious,
	},
	parameters: { layout: "padded" },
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

/** Next moves the current-page marker and reports which step made the change. */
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
	tags: ["!dev", "!autodocs"],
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
