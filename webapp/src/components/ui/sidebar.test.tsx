import { act, cleanup, fireEvent, render, screen } from "@testing-library/react";
import { settle } from "@ui-sdk/core/testing";
import { afterEach, describe, expect, it } from "vitest";
import { SIDEBAR_SHORTCUT } from "@/lib/keyboard-shortcuts";

import { Dialog, DialogContent, DialogTitle } from "@/components/ui/dialog";
import { SidebarProvider, SidebarTrigger } from "@/components/ui/sidebar";

afterEach(cleanup);

const expanded = () =>
	screen
		.getByRole("button", { name: "Toggle sidebar", hidden: true })
		.getAttribute("aria-expanded");

describe("the sidebar's keys", () => {
	it("leave an embedded sidebar alone when the shell shortcut runs", () => {
		render(
			<>
				<SidebarProvider shortcut={SIDEBAR_SHORTCUT.keys[0]}>
					<SidebarTrigger />
				</SidebarProvider>
				<SidebarProvider>
					<SidebarTrigger aria-label="Toggle embedded navigation" />
				</SidebarProvider>
			</>,
		);
		fireEvent.keyDown(document.body, { key: "b", ctrlKey: true });
		expect(expanded()).toBe("false");
		expect(
			screen
				.getByRole("button", { name: "Toggle embedded navigation" })
				.getAttribute("aria-expanded"),
		).toBe("true");
	});

	it("fold the sidebar from the page, and leave a text field's Ctrl+B to the field", () => {
		render(
			<SidebarProvider shortcut={SIDEBAR_SHORTCUT.keys[0]}>
				<SidebarTrigger />
				<textarea aria-label="Note" />
			</SidebarProvider>,
		);
		fireEvent.keyDown(document.body, { key: "b", ctrlKey: true });
		expect(expanded()).toBe("false");
		fireEvent.keyDown(document.body, { key: "b", metaKey: true });
		expect(expanded()).toBe("true");

		const note = screen.getByRole("textbox", { name: "Note" });
		note.focus();
		expect(fireEvent.keyDown(note, { key: "b", ctrlKey: true })).toBe(true);
		expect(expanded()).toBe("true");
	});

	it("wait while a modal dialog is open", async () => {
		render(
			<SidebarProvider shortcut={SIDEBAR_SHORTCUT.keys[0]}>
				<SidebarTrigger />
				<Dialog open>
					<DialogContent>
						<DialogTitle>Delete the team</DialogTitle>
					</DialogContent>
				</Dialog>
			</SidebarProvider>,
		);
		await act(settle);
		fireEvent.keyDown(screen.getByRole("dialog", { name: "Delete the team" }), {
			key: "b",
			ctrlKey: true,
		});
		expect(expanded()).toBe("true");
	});
});
