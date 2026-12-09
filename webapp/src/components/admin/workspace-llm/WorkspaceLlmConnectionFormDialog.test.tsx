import { fireEvent, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";

import type { WorkspaceLlmConnection } from "@tumaet/hephaestus-sdk/generated/types.gen";

import {
	WorkspaceLlmConnectionFormDialog,
	type WorkspaceLlmConnectionFormDialogProps,
} from "./WorkspaceLlmConnectionFormDialog";

const connection: WorkspaceLlmConnection = {
	id: 7,
	slug: "custom",
	displayName: "Custom endpoint",
	apiProtocol: "openai-responses",
	purposes: ["PRACTICE_REVIEW", "CONVERSATION"],
	authMode: "BEARER",
	baseUrl: "https://llm.example.test/v1",
	enabled: true,
	hasApiKey: true,
	apiKeyLast4: "ab12",
	createdAt: new Date("2026-07-01T00:00:00Z"),
};

function renderDialog(onUpdate = vi.fn<WorkspaceLlmConnectionFormDialogProps["onUpdate"]>()) {
	render(
		<WorkspaceLlmConnectionFormDialog
			open
			onOpenChange={vi.fn()}
			editing={connection}
			pending={false}
			onCreate={vi.fn()}
			onUpdate={onUpdate}
		/>,
	);
	return onUpdate;
}

describe("WorkspaceLlmConnectionFormDialog", () => {
	it("starts a new connection inactive", () => {
		render(
			<WorkspaceLlmConnectionFormDialog
				open
				onOpenChange={vi.fn()}
				editing={null}
				pending={false}
				onCreate={vi.fn()}
				onUpdate={vi.fn()}
			/>,
		);
		expect(screen.getByRole("switch", { name: "Active" }).getAttribute("aria-checked")).toBe(
			"false",
		);
	});

	it("creates a connection for the API the admin chooses", async () => {
		const onCreate = vi.fn<WorkspaceLlmConnectionFormDialogProps["onCreate"]>();
		render(
			<WorkspaceLlmConnectionFormDialog
				open
				onOpenChange={vi.fn()}
				editing={null}
				pending={false}
				onCreate={onCreate}
				onUpdate={vi.fn()}
			/>,
		);
		fireEvent.change(screen.getByLabelText("Display name"), { target: { value: "Claude" } });
		await userEvent.click(screen.getByRole("combobox", { name: "API" }));
		await userEvent.click(await screen.findByRole("option", { name: "Messages API (Anthropic)" }));
		screen.getByText(/^Anthropic’s native API\./u);
		expect(screen.getByLabelText<HTMLInputElement>("Base URL").value).toBe(
			"https://api.anthropic.com",
		);
		await userEvent.click(screen.getByRole("button", { name: "Add provider" }));
		expect(onCreate).toHaveBeenCalledWith(
			expect.objectContaining({
				displayName: "Claude",
				apiProtocol: "anthropic-messages",
				baseUrl: "https://api.anthropic.com",
			}),
		);
	});

	it("keeps endpoint routing immutable after creation", () => {
		const onUpdate = renderDialog();
		expect(screen.getByLabelText<HTMLInputElement>("Base URL").disabled).toBe(true);
		expect(screen.queryByRole("combobox", { name: "Endpoint preset" })).toBeNull();
		expect(screen.queryByRole("combobox", { name: "API" })).toBeNull();
		expect(screen.getByLabelText<HTMLInputElement>("API").value).toBe("Responses API");
		expect(screen.queryByLabelText("Slug")).toBeNull();
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
		const update = onUpdate.mock.calls[0]?.[1];
		expect(update).toStrictEqual({
			displayName: "Custom endpoint",
			enabled: true,
		});
	});

	it("lets a workspace admin deactivate a connection and remove its stored key", () => {
		const onUpdate = renderDialog();
		const region = screen.getByRole("status");
		expect(region.textContent).toBe("");
		fireEvent.click(screen.getByRole("switch", { name: "Active" }));
		expect(region.textContent).toContain("All workspace models will stop immediately");
		fireEvent.click(screen.getByRole("checkbox", { name: /remove stored api key/iu }));
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
		expect(onUpdate).toHaveBeenCalledWith(
			connection.id,
			expect.objectContaining({ enabled: false, clearApiKey: true }),
		);
	});

	it("saves a declared connection platform", async () => {
		const onUpdate = renderDialog();
		await userEvent.click(screen.getByRole("button", { name: /Service receiving requests/u }));
		await userEvent.click(await screen.findByRole("option", { name: "Microsoft Azure" }));
		await userEvent.click(screen.getByRole("button", { name: "Save changes" }));
		expect(onUpdate).toHaveBeenCalledWith(
			connection.id,
			expect.objectContaining({ connectionPlatform: "AZURE" }),
		);
	});
});
