import { CatchBoundary } from "@tanstack/react-router";
import { act, cleanup, render, screen, waitFor } from "@testing-library/react";
import { settle } from "@ui-sdk/core/testing";
import { afterEach, expect, it, vi } from "vitest";

import { DrawerTitle } from "@/components/ui/drawer";
import { pageBridge } from "@/lib/page-tools/bridge";
import { deferred } from "@/test/async";

import type { DetailStackEntry } from "./detail-stack";
import { DetailDrawerStack } from "./DetailDrawerStack";

afterEach(cleanup);

const level: DetailStackEntry = { kind: "practice", id: "describe-what-and-why" };
const title = "practice · describe-what-and-why";

function Page({
	stack,
	onClose = vi.fn<(depth: number) => void>(),
}: {
	stack: DetailStackEntry[];
	onClose?: (depth: number) => void;
}) {
	return (
		<>
			<button type="button">Open level</button>
			<DetailDrawerStack stack={stack} onClose={onClose}>
				{(entry) => (
					<>
						<DrawerTitle>{`${entry.kind} · ${entry.id}`}</DrawerTitle>
						<button type="button">Inside</button>
					</>
				)}
			</DetailDrawerStack>
		</>
	);
}

async function openFromTheAddress() {
	const view = render(<Page stack={[]} />);
	const opener = screen.getByRole("button", { name: "Open level" });
	opener.focus();
	// As a level opened from the address, the drawer finds nothing focused to return to.
	opener.blur();
	view.rerender(<Page stack={[level]} />);
	await act(settle);
	await act(settle);
	return { ...view, opener };
}

it("gives focus back to the opener when the address drops the whole stack", async () => {
	const { rerender, opener } = await openFromTheAddress();
	screen.getByRole("button", { name: "Inside" }).focus();

	rerender(<Page stack={[]} />);

	await waitFor(() => expect(document.activeElement).toBe(opener));
});

const noClose = vi.fn<(depth: number) => void>();

/** A row of a list: a new `rowKey` draws its menu button again, with the same id. */
function Row({ rowKey, stack }: { rowKey: string; stack: DetailStackEntry[] }) {
	return (
		<>
			<button key={rowKey} type="button" id="row-menu">
				Row menu
			</button>
			<DetailDrawerStack stack={stack} onClose={noClose}>
				{(entry) => <DrawerTitle>{`${entry.kind} · ${entry.id}`}</DrawerTitle>}
			</DetailDrawerStack>
		</>
	);
}

it("gives focus back to the control that the page drew again in the opener's place", async () => {
	const { rerender } = render(<Row rowKey="first" stack={[]} />);
	const opener = screen.getByRole("button", { name: "Row menu" });
	opener.focus();
	// The list reads again while the level is open, and draws the row again.
	rerender(<Row rowKey="second" stack={[level]} />);
	await act(settle);
	await act(settle);
	expect(opener.isConnected).toBe(false);

	rerender(<Row rowKey="second" stack={[]} />);

	const drawnAgain = screen.getByRole("button", { name: "Row menu" });
	await waitFor(() => expect(document.activeElement).toBe(drawnAgain));
});

function RowWithMenu({ menuOpen, stack }: { menuOpen: boolean; stack: DetailStackEntry[] }) {
	return (
		<>
			<button type="button">Row menu</button>
			{menuOpen && (
				<div role="menu" aria-label="Row menu">
					<button type="button" role="menuitem">
						Show trace
					</button>
				</div>
			)}
			<DetailDrawerStack stack={stack} onClose={noClose}>
				{(entry) => <DrawerTitle>{`${entry.kind} · ${entry.id}`}</DrawerTitle>}
			</DetailDrawerStack>
		</>
	);
}

it("keeps the control that opened a menu as the opener, not the item of the menu", async () => {
	const { rerender } = render(<RowWithMenu menuOpen stack={[]} />);
	const trigger = screen.getByRole("button", { name: "Row menu" });
	trigger.focus();
	screen.getByRole("menuitem", { name: "Show trace" }).focus();
	rerender(<RowWithMenu menuOpen={false} stack={[level]} />);
	await act(settle);
	await act(settle);

	rerender(<RowWithMenu menuOpen={false} stack={[]} />);

	await waitFor(() => expect(document.activeElement).toBe(trigger));
});

function PageWithHeading({ stack }: { stack: DetailStackEntry[] }) {
	return (
		<>
			<h1 id="page-heading" tabIndex={-1}>
				Work
			</h1>
			<DetailDrawerStack stack={stack} onClose={noClose} removedFocusId="page-heading">
				{(entry) => <DrawerTitle>{`${entry.kind} · ${entry.id}`}</DrawerTitle>}
			</DetailDrawerStack>
		</>
	);
}

it("gives focus to the heading of the page when the address opened the stack", async () => {
	// The page mounts with the level open, so no control of the page had focus before it.
	const { rerender } = render(<PageWithHeading stack={[level]} />);
	await act(settle);
	await act(settle);

	rerender(<PageWithHeading stack={[]} />);

	const heading = screen.getByRole("heading", { name: "Work" });
	await waitFor(() => expect(document.activeElement).toBe(heading));
});

it("lets an agent find a level by its title and close it", async () => {
	const onClose = vi.fn<(depth: number) => void>();
	const { rerender } = await openFromTheAddress();
	rerender(<Page stack={[level]} onClose={onClose} />);

	const { agent } = await pageBridge();
	const drawer = agent.snapshot().find((entry) => entry.component === "drawer");
	expect(drawer?.label).toBe(title);
	const result = await agent.act({ steps: [{ ref: title, action: "setOpen", args: [false] }] });

	expect(result.ok, result.error?.message).toBe(true);
	await waitFor(() => expect(onClose).toHaveBeenCalledWith(0));
});

it("stands in for the first level while its code loads, then opens the level", async () => {
	// A new copy of each module: the setup of this file has loaded the code of a level already.
	vi.resetModules();
	const code = deferred();
	vi.doMock("./level-frame", async (original) => {
		await code.promise;
		return original();
	});
	const fresh = {
		...(await import("./DetailDrawerStack")),
		...(await import("@/components/ui/drawer")),
	};
	const onClose = vi.fn<(depth: number) => void>();
	await act(async () => {
		render(
			<fresh.DetailDrawerStack stack={[level]} onClose={onClose}>
				{(entry) => <fresh.DrawerTitle>{`${entry.kind} · ${entry.id}`}</fresh.DrawerTitle>}
			</fresh.DetailDrawerStack>,
		);
	});

	expect(screen.queryByRole("dialog")).toBeNull();
	await screen.findByRole("dialog", { name: "Loading details…" }, { timeout: 3000 });

	code.resolve();

	await screen.findByRole("dialog", { name: title });
	expect(screen.queryByRole("dialog", { name: "Loading details…" })).toBeNull();
	expect(onClose).not.toHaveBeenCalled();
	vi.doUnmock("./level-frame");
}, 15_000);

it("gives a failed load of the level code to the boundary of the page", async () => {
	vi.resetModules();
	vi.doMock("./level-frame", () => {
		throw new Error("The chunk is gone");
	});
	const { DetailDrawerStack: Stack } = await import("./DetailDrawerStack");
	// React reports the error that the boundary catches.
	const reported = vi.spyOn(console, "error").mockReturnValue(undefined);
	await act(async () => {
		render(
			<CatchBoundary getResetKey={() => "page"} errorComponent={() => <p>Reload the page</p>}>
				<Stack stack={[level]} onClose={vi.fn<(depth: number) => void>()}>
					{() => null}
				</Stack>
			</CatchBoundary>,
		);
	});

	await screen.findByText("Reload the page");
	reported.mockRestore();
	vi.doUnmock("./level-frame");
});
