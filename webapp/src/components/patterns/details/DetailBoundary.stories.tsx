import { Link, linkOptions, useLocation } from "@tanstack/react-router";
import { lazy } from "react";
import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { Button } from "@/components/ui/button";
import { expectSettledVisible } from "@/stories/overlay";
import { deferred } from "@/test/async";
import {
	DetailBoundary,
	type DetailAddress,
	type DetailView,
	useDetailLink,
	useDismissDetail,
	useSelectedDetailPath,
} from "./DetailBoundary";

function ItemLink({ itemId, title }: { itemId: string; title: string }) {
	const detailLink = useDetailLink();
	return (
		<Link
			{...detailLink(
				linkOptions({
					to: "/w/$workspaceSlug/work/items/$itemId",
					params: { workspaceSlug: "acme", itemId },
				}),
			)}
		>
			{title}
		</Link>
	);
}
const list = "/w/acme/work?repo=acme/web";
const first = "/w/acme/work/items/12";
const second = "/w/acme/work/items/15";
function resolve({ pathname }: DetailAddress): DetailView | undefined {
	if (pathname === first) {
		return {
			title: "Fix the login form",
			content: <ItemLink itemId="15" title="Update the tests" />,
		};
	}
	if (pathname === second) {
		return {
			title: "Update the tests",
			content: <p>Check that the form keeps the email address.</p>,
		};
	}
	return undefined;
}

function Work() {
	const location = useLocation();
	const selected = useSelectedDetailPath();
	return (
		<>
			<output data-selected={selected} data-page={location.pathname}>
				{location.maskedLocation?.href ?? location.href}
			</output>
			<p>
				<ItemLink itemId="12" title="Fix the login form" />
			</p>
		</>
	);
}

const meta = preview.meta({
	component: DetailBoundary,
	parameters: { router: { initialUrl: list }, docs: isolatedDocs },
	args: { workspaceSlug: "acme", resolve, children: <Work /> },
});
async function openItem() {
	const link = screen.getByRole("link", { name: "Fix the login form" });
	await expect(link).toHaveAttribute("href", first);
	await userEvent.click(link);
	const dialog = await screen.findByRole("dialog", { name: "Fix the login form" });
	await expectSettledVisible(dialog);
	return within(dialog);
}
async function openDefaultItem() {
	if (window.innerWidth >= 768) {
		return openItem();
	}
	await userEvent.click(screen.getByRole("link", { name: "Fix the login form" }));
	await expect(await screen.findByText(first)).toHaveAttribute("data-page", first);
	await expect(screen.queryByRole("dialog")).toBeNull();
	return null;
}

export const Open = meta.story({
	play: async () => {
		const item = await openDefaultItem();
		if (!item) {
			return;
		}
		item.getByRole("button", { name: "Close" });
		await expect(item.queryByRole("button", { name: "Back" })).toBeNull();
	},
});
const PendingContent = lazy(async () => deferred<{ default: () => null }>().promise);
export const Loading = meta.story({
	args: {
		resolve: (address) => {
			const view = resolve(address);
			return view && address.pathname === second ? { ...view, content: <PendingContent /> } : view;
		},
	},
	play: async () => {
		const item = await openItem();
		await userEvent.click(item.getByRole("link", { name: "Update the tests" }));
		const loading = within(await screen.findByRole("dialog", { name: "Update the tests" }));
		await expect(loading.findByText("Loading details…")).resolves.toBeInTheDocument();
		await userEvent.click(loading.getByRole("button", { name: "Back" }));
		await screen.findByRole("dialog", { name: "Fix the login form" });
	},
});
export const History = meta.story({
	args: {
		resolve: (address) => {
			const view = resolve(address);
			return view && address.pathname === first
				? {
						...view,
						content: (
							<div>
								<div className="h-screen" />
								{view.content}
							</div>
						),
					}
				: view;
		},
	},
	play: async ({ canvas }) => {
		const item = await openDefaultItem();
		if (!item) {
			return;
		}
		const region = item.getByRole("region");
		const scrolled = fn();
		region.addEventListener("scroll", scrolled, { once: true });
		region.scrollTop = region.scrollHeight;
		const position = region.scrollTop;
		await expect(position).toBeGreaterThan(0);
		await waitFor(async () => expect(scrolled).toHaveBeenCalled());
		await userEvent.click(item.getByRole("link", { name: "Update the tests" }));
		const next = await screen.findByRole("dialog", { name: "Update the tests" });
		await expect(screen.getAllByRole("dialog")).toHaveLength(1);
		canvas.getByText(second);
		await userEvent.click(within(next).getByRole("button", { name: "Back" }));
		const previous = await screen.findByRole("dialog", { name: "Fix the login form" });
		await waitFor(async () =>
			expect(within(previous).getByRole("region").scrollTop).toBe(position),
		);
		await userEvent.click(within(previous).getByRole("link", { name: "Update the tests" }));
		await screen.findByRole("dialog", { name: "Update the tests" });
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(screen.queryByRole("dialog")).toBeNull());
		await expect(canvas.getByText(list)).toBeVisible();
	},
});
export const Expand = meta.story({
	play: async ({ canvas }) => {
		const item = await openDefaultItem();
		if (!item) {
			return;
		}
		const expand = item.getByRole("link", { name: "Expand" });
		await expect(expand).toHaveAttribute("href", first);
		await userEvent.click(expand);
		await waitFor(async () => expect(screen.queryByRole("dialog")).toBeNull());
		await expect(canvas.getByText(first)).toBeVisible();
	},
});

/** When the resolver cannot confirm access, leave navigation to the page guard. */
export const Unresolved = meta.story({
	args: { resolve: () => undefined },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("link", { name: "Fix the login form" }));
		await expect(await canvas.findByText(first)).toHaveAttribute("data-page", first);
		await expect(screen.queryByRole("dialog")).toBeNull();
	},
});

export const Phone = meta.story({
	globals: { viewport: { value: "phone390", isRotated: false } },
	play: async () => {
		await openDefaultItem();
		await expect(screen.getByText(first)).toBeVisible();
	},
});

function ReturnToList() {
	const dismiss = useDismissDetail();
	return (
		<Button variant="outline" onClick={dismiss}>
			Return to list
		</Button>
	);
}

function resolveList(address: DetailAddress): DetailView | undefined {
	const view = resolve(address);
	if (!view) {
		return;
	}
	return {
		...view,
		...(address.pathname === second && {
			titleInContent: true,
			content: (
				<>
					<h2>{view.title}</h2>
					{view.content}
					<ReturnToList />
				</>
			),
		}),
		navigation: {
			noun: "item",
			previous: address.pathname === second ? { to: first } : undefined,
			next: address.pathname === first ? { to: second } : undefined,
		},
	};
}

async function openListItem() {
	const panel = await openItem();
	const dialog = screen.getByRole("dialog");
	if (window.innerWidth < 1152) {
		await expect(dialog).toHaveAttribute("aria-modal", "true");
		if (window.innerWidth < 768) {
			await expect(dialog.getBoundingClientRect().width).toBe(window.innerWidth);
		}
	} else {
		await expect(dialog).not.toHaveAttribute("aria-modal", "true");
		await expect(screen.getByRole("link", { name: "Fix the login form" })).toBeVisible();
	}
	return panel;
}
export const BesideList = meta.story({
	args: { mode: "list", resolve: resolveList },
	decorators: [
		(Story) => (
			<DetailBoundary workspaceSlug="acme" resolve={resolve}>
				<Story />
			</DetailBoundary>
		),
	],
	play: async ({ canvas }) => {
		const item = await openListItem();
		await userEvent.keyboard("{ArrowDown}");
		await screen.findByRole("dialog", { name: "Update the tests" });
		await expect(canvas.getByText(second)).toHaveAttribute("data-selected", second);
		await userEvent.keyboard("{ArrowUp}");
		await screen.findByRole("dialog", { name: "Fix the login form" });
		await userEvent.click(item.getByRole("link", { name: "Update the tests" }));
		const next = await screen.findByRole("dialog", {
			name: "Fix the login form › Update the tests",
		});
		await expect(screen.getAllByRole("dialog")).toHaveLength(1);
		await expect(canvas.getByText(second)).toHaveAttribute("data-selected", first);
		await expect(within(next).getByRole("heading", { name: "Update the tests" })).toBeVisible();
		await userEvent.click(within(next).getByRole("button", { name: "Back" }));
		await screen.findByRole("dialog", { name: "Fix the login form" });
		await userEvent.click(item.getByRole("button", { name: "Close" }));
		await waitFor(async () => expect(screen.queryByRole("dialog")).toBeNull());
		await expect(canvas.getByText(list)).toBeVisible();
		await openItem();
	},
});
export const ListPhone = meta.story({
	args: { mode: "list", resolve: resolveList },
	globals: { viewport: { value: "phone390", isRotated: false } },
	play: async ({ canvas }) => {
		await openListItem();
		await expect(canvas.getByText(first)).toHaveAttribute("data-page", "/w/acme/work");
		const panel = within(screen.getByRole("dialog"));
		await userEvent.click(panel.getByRole("link", { name: "Update the tests" }));
		await userEvent.click(await panel.findByRole("button", { name: "Return to list" }));
		await waitFor(async () => expect(screen.queryByRole("dialog")).toBeNull());
		await expect(canvas.getByText(list)).toBeVisible();
		await openListItem();
	},
});

export const ListTablet = meta.story({
	args: { mode: "list", resolve: resolveList },
	globals: { viewport: { value: "tablet", isRotated: false } },
	play: async () => {
		await openListItem();
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(screen.queryByRole("dialog")).toBeNull());
		await openListItem();
	},
});
