import { act, fireEvent, render, screen } from "@testing-library/react";
import { settle } from "@ui-sdk/core/testing";
import { describe, expect, it, vi } from "vitest";

import type { LlmModel } from "@/api/types.gen";

import {
	AdminLlmModelAccessDialog,
	type AdminLlmModelAccessDialogProps,
} from "./AdminLlmModelAccessDialog";

const model: LlmModel = {
	dataHandlingTier: "UNDECLARED",
	id: 7,
	slug: "gpt-5",
	displayName: "GPT-5",
	upstreamModelId: "gpt-5",
	connectionId: 1,
	connectionDisplayName: "OpenAI",
	enabled: true,
	readiness: "PRICE_MISSING",
	reasoningEffort: "MEDIUM",
	visibility: "PUBLIC",
	grantedWorkspaceIds: [],
	limits: { contextWindow: 128_000, maxOutputTokens: 16_384, bounded: true },
	createdAt: new Date("2026-07-01T00:00:00Z"),
};

const workspaces = [
	{ id: 10, displayName: "Alpha", workspaceSlug: "alpha" },
	{ id: 11, displayName: "Beta", workspaceSlug: "beta" },
];

describe("AdminLlmModelAccessDialog", () => {
	it("makes an access reduction and its immediate effect explicit", () => {
		render(
			<AdminLlmModelAccessDialog
				workspacesRetryPending={false}
				open
				onOpenChange={vi.fn()}
				model={model}
				workspaceOptions={workspaces}
				pending={false}
				onSave={vi.fn()}
			/>,
		);

		fireEvent.click(screen.getByRole("radio", { name: /^Selected workspaces/iu }));
		screen.getByText(/Workspaces that lose access must choose another model/iu);
		screen.getByText(/no workspace will be able to use this model/iu);
	});

	it("saves the selected workspace allowlist", async () => {
		const onSave = vi.fn<AdminLlmModelAccessDialogProps["onSave"]>();
		render(
			<AdminLlmModelAccessDialog
				workspacesRetryPending={false}
				open
				onOpenChange={vi.fn()}
				model={{ ...model, visibility: "GRANTED", grantedWorkspaceIds: [10] }}
				workspaceOptions={workspaces}
				pending={false}
				onSave={onSave}
			/>,
		);

		await act(settle);
		fireEvent.click(screen.getByRole("combobox", { name: "Workspaces" }));
		fireEvent.click(await screen.findByRole("option", { name: /beta/iu }));

		expect(screen.getByRole("option", { name: /alpha/iu }).getAttribute("aria-selected")).toBe(
			"true",
		);
		expect(screen.getByRole("option", { name: /beta/iu }).getAttribute("aria-selected")).toBe(
			"true",
		);
		expect(screen.getByRole("combobox", { name: "Workspaces" }).textContent).toContain(
			"2 selected",
		);

		fireEvent.click(screen.getByRole("button", { name: "Save access" }));

		expect(onSave).toHaveBeenCalledWith({ visibility: "GRANTED", workspaceIds: [10, 11] });
	});

	it("keeps an unsaved selection when the model is refetched underneath it", async () => {
		const granted = { ...model, visibility: "GRANTED" as const, grantedWorkspaceIds: [10, 11] };
		const props = {
			open: true as const,
			onOpenChange: vi.fn(),
			workspaceOptions: workspaces,
			pending: false,
			onSave: vi.fn(),
		};
		const { rerender } = render(
			<AdminLlmModelAccessDialog workspacesRetryPending={false} {...props} model={granted} />,
		);

		await act(settle);
		fireEvent.click(screen.getByRole("combobox", { name: "Workspaces" }));
		fireEvent.click(await screen.findByRole("option", { name: /beta/iu }));
		expect(screen.getByRole("option", { name: /beta/iu }).getAttribute("aria-selected")).toBe(
			"false",
		);

		rerender(
			<AdminLlmModelAccessDialog
				workspacesRetryPending={false}
				{...props}
				model={{ ...granted, grantedWorkspaceIds: [10, 11] }}
			/>,
		);

		expect(screen.getByRole("option", { name: /beta/iu }).getAttribute("aria-selected")).toBe(
			"false",
		);
		expect(screen.getByRole("combobox", { name: "Workspaces" }).textContent).toContain("Alpha");
	});

	it("distinguishes future restrictions from removing current workspace access", async () => {
		render(
			<AdminLlmModelAccessDialog
				workspacesRetryPending={false}
				open
				onOpenChange={vi.fn()}
				model={model}
				workspaceOptions={workspaces}
				pending={false}
				onSave={vi.fn()}
			/>,
		);

		fireEvent.click(screen.getByRole("radio", { name: /^Selected workspaces/iu }));
		await act(settle);
		fireEvent.click(screen.getByRole("combobox", { name: "Workspaces" }));
		fireEvent.click(await screen.findByRole("option", { name: /alpha/iu }));
		fireEvent.click(await screen.findByRole("option", { name: /beta/iu }));

		screen.getByText("New workspaces will need your approval");
		expect(
			screen.queryByText(/Workspaces that lose access must choose another model/iu),
		).toBeNull();
	});

	it("can grant public access even when the workspace directory is unavailable", () => {
		const onSave = vi.fn<AdminLlmModelAccessDialogProps["onSave"]>();
		render(
			<AdminLlmModelAccessDialog
				workspacesRetryPending={false}
				open
				onOpenChange={vi.fn()}
				model={{ ...model, visibility: "GRANTED", grantedWorkspaceIds: [10] }}
				workspaceOptions={[]}
				workspacesError={{ status: 503, detail: "Directory unavailable." }}
				pending={false}
				onSave={onSave}
			/>,
		);

		screen.getByText("We could not load workspaces");
		expect(screen.getByRole<HTMLButtonElement>("button", { name: "Save access" }).disabled).toBe(
			true,
		);

		fireEvent.click(screen.getByRole("radio", { name: /^All workspaces/iu }));
		const save = screen.getByRole<HTMLButtonElement>("button", { name: "Save access" });
		expect(save.disabled).toBe(false);

		fireEvent.click(save);
		expect(onSave).toHaveBeenCalledWith({ visibility: "PUBLIC" });
	});
});
