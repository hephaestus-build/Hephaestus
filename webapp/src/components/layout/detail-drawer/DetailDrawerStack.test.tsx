import { act, cleanup, render, screen, waitFor } from "@testing-library/react";
import { settle } from "@ui-sdk/core/testing";
import { afterEach, expect, it, vi } from "vitest";

import { DrawerTitle } from "@/components/ui/drawer";
import { pageBridge } from "@/lib/page-tools/bridge";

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
