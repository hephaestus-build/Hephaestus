import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";

import type { LlmModel } from "@/api/types.gen";

import { AdminLlmModelsSection, type AdminLlmModelsSectionProps } from "./AdminLlmModelsSection";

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
	visibility: "GRANTED",
	grantedWorkspaceIds: [10],
	limits: { contextWindow: 128_000, maxOutputTokens: 16_384, bounded: true },
	createdAt: new Date("2026-07-01T00:00:00Z"),
};

const connection: AdminLlmModelsSectionProps["connection"] = {
	displayName: "OpenAI",
	apiProtocol: "openai-responses",
	purposes: ["PRACTICE_REVIEW", "CONVERSATION"],
};

describe("AdminLlmModelsSection", () => {
	it("offers a discoverable access-management action", () => {
		const onManageAccess = vi.fn<AdminLlmModelsSectionProps["onManageAccess"]>();
		render(
			<AdminLlmModelsSection
				connection={connection}
				workspaceOptions={[{ id: 10, displayName: "Alpha", workspaceSlug: "alpha" }]}
				models={[model]}
				mutatingIds={new Set<number>()}
				onAdd={vi.fn()}
				onEdit={vi.fn()}
				onManageAccess={onManageAccess}
				onCompleteCacheRates={vi.fn()}
				onDelete={vi.fn()}
			/>,
		);

		screen.getByRole("heading", { name: "Models on OpenAI" });
		screen.getByText("Responses API");
		fireEvent.click(screen.getByRole("button", { name: "Manage access for GPT-5" }));
		expect(onManageAccess).toHaveBeenCalledWith(model);
		screen.getByRole("columnheader", { name: "Workspace access" });
		screen.getByText("Alpha");
	});

	it("closes the delete confirm on confirming, while the DELETE is still in flight", async () => {
		const onDelete = vi.fn();
		const props = {
			connection,
			workspaceOptions: [{ id: 10, displayName: "Alpha", workspaceSlug: "alpha" }],
			onAdd: vi.fn(),
			onEdit: vi.fn(),
			onManageAccess: vi.fn(),
			onCompleteCacheRates: vi.fn(),
			onDelete,
		};
		const { rerender } = render(
			<AdminLlmModelsSection {...props} models={[model]} mutatingIds={new Set<number>()} />,
		);

		fireEvent.click(screen.getByRole("button", { name: "Delete GPT-5" }));
		fireEvent.click(screen.getByRole("button", { name: "Delete model" }));
		expect(onDelete).toHaveBeenCalledExactlyOnceWith(model);

		rerender(<AdminLlmModelsSection {...props} models={[]} mutatingIds={new Set([model.id])} />);

		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
		screen.getByRole("cell", { name: "No models yet. Add a model so workspaces can pick it." });
	});
});
