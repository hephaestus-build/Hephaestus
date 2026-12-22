import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";

import type { ItemRef } from "@/api/types.gen";

import type { CopyOnTheWork as CopyOnTheWorkData } from "@/components/practice-vocabulary/copy-on-the-work";
import type { CopyCommands } from "./copy-commands";
import { CopyOnTheWork } from "./CopyOnTheWork";

const ITEM: ItemRef = { id: "pr-42", kind: "PULL_REQUEST", label: "#42" };

function posted(
	commands: Omit<CopyCommands, "revision">,
	revision = "r1",
): CopyOnTheWorkData & CopyCommands {
	return {
		copyState: "POSTED",
		item: ITEM,
		postedAt: new Date("2026-12-01T10:00:00Z"),
		copies: [{ id: "c-1", kind: "REVIEW", postedAt: new Date("2026-12-01T10:00:00Z") }],
		problems: [],
		revision,
		...commands,
	};
}

describe("a preview of a command the card no longer offers", () => {
	it("closes when another command starts, so it cannot be confirmed", async () => {
		const onConfirm = vi.fn();
		const { rerender } = render(
			<CopyOnTheWork
				state={{ status: "ready", copy: posted({ allowedCommands: ["WITHDRAW"] }) }}
				onConfirm={onConfirm}
			/>,
		);
		await userEvent.click(screen.getByRole("button", { name: "Withdraw" }));
		screen.getByRole("alertdialog", { name: "Withdraw the copy from the work?" });

		rerender(
			<CopyOnTheWork
				state={{
					status: "ready",
					copy: posted({ allowedCommands: [], pendingCommand: { command: "WITHDRAW" } }),
				}}
				onConfirm={onConfirm}
			/>,
		);

		expect(screen.queryByRole("button", { name: "Withdraw" })).toBeNull();
		expect(screen.getByRole("status").textContent).toBe("Taking the copy off the work…");
		expect(onConfirm).not.toHaveBeenCalled();
	});

	it("says that it checks, not that a command runs, while the card that lists it is out of date", () => {
		render(
			<CopyOnTheWork
				state={{
					status: "ready",
					copy: posted({ allowedCommands: [], pendingCommand: { command: "POST_EXACT" } }),
				}}
				checking
				onConfirm={vi.fn()}
			/>,
		);
		expect(screen.getByRole("status").textContent).toBe("Checking the copy again…");
	});

	it("keeps the status region mounted while no command runs, so a start is announced", () => {
		render(
			<CopyOnTheWork
				state={{ status: "ready", copy: posted({ allowedCommands: ["WITHDRAW"] }) }}
				onConfirm={vi.fn()}
			/>,
		);
		expect(screen.getByRole("status").textContent).toBe("");
	});
});

describe("a confirmation names the revision its preview showed", () => {
	it("sends the revision of the card at the time the preview opened", async () => {
		const onConfirm = vi.fn();
		render(
			<CopyOnTheWork
				state={{ status: "ready", copy: posted({ allowedCommands: ["WITHDRAW"] }, "r1") }}
				onConfirm={onConfirm}
			/>,
		);
		await userEvent.click(screen.getByRole("button", { name: "Withdraw" }));
		const dialog = await screen.findByRole("alertdialog", {
			name: "Withdraw the copy from the work?",
		});
		await userEvent.click(within(dialog).getByRole("button", { name: "Withdraw" }));
		expect(onConfirm).toHaveBeenCalledExactlyOnceWith({ command: "WITHDRAW" }, "r1");
	});

	it("closes a preview that a newer read changed under, so it cannot confirm on a newer revision", async () => {
		const onConfirm = vi.fn();
		const { rerender } = render(
			<CopyOnTheWork
				state={{ status: "ready", copy: posted({ allowedCommands: ["WITHDRAW"] }, "r1") }}
				onConfirm={onConfirm}
			/>,
		);
		await userEvent.click(screen.getByRole("button", { name: "Withdraw" }));
		screen.getByRole("alertdialog", { name: "Withdraw the copy from the work?" });

		rerender(
			<CopyOnTheWork
				state={{ status: "ready", copy: posted({ allowedCommands: ["WITHDRAW"] }, "r2") }}
				onConfirm={onConfirm}
			/>,
		);

		expect(screen.queryByRole("alertdialog")).toBeNull();
		expect(onConfirm).not.toHaveBeenCalled();
	});
});

describe("a confirmation on its way", () => {
	it("closes an open preview and offers no command until the card is read again", async () => {
		const onConfirm = vi.fn();
		const copy = posted({ allowedCommands: ["WITHDRAW"] });
		const { rerender } = render(
			<CopyOnTheWork state={{ status: "ready", copy }} onConfirm={onConfirm} />,
		);
		await userEvent.click(screen.getByRole("button", { name: "Withdraw" }));
		screen.getByRole("alertdialog", { name: "Withdraw the copy from the work?" });

		rerender(<CopyOnTheWork state={{ status: "ready", copy }} sending onConfirm={onConfirm} />);

		expect(screen.queryByRole("alertdialog")).toBeNull();
		expect(screen.queryByRole("button", { name: "Withdraw" })).toBeNull();
		expect(screen.getByRole("status").textContent).toBe("Sending your command…");
		expect(onConfirm).not.toHaveBeenCalled();
	});
});
