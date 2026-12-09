import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";

import type { ItemRef } from "@tumaet/hephaestus-sdk/generated/types.gen";

import type { CopyCommands } from "./copy-commands";
import type { CopyOnTheWork as CopyOnTheWorkData } from "./copy-on-the-work";
import { CopyOnTheWork } from "./CopyOnTheWork";

const ITEM: ItemRef = { id: "pr-42", kind: "PULL_REQUEST", label: "#42" };

function posted(commands: CopyCommands): CopyOnTheWorkData & CopyCommands {
	return {
		copyState: "POSTED",
		item: ITEM,
		postedAt: new Date("2026-12-01T10:00:00Z"),
		copies: [{ id: "c-1", kind: "REVIEW", postedAt: new Date("2026-12-01T10:00:00Z") }],
		problems: [],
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
