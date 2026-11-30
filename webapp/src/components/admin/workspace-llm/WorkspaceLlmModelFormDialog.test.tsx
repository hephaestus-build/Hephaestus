import { fireEvent, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";

import type { WorkspaceLlmModel } from "@/api/types.gen";

import {
	WorkspaceLlmModelFormDialog,
	type WorkspaceLlmModelFormDialogProps,
} from "./WorkspaceLlmModelFormDialog";

describe("WorkspaceLlmModelFormDialog", () => {
	it("keeps a new model inactive unless the workspace admin explicitly activates it", () => {
		const onCreate = vi.fn<WorkspaceLlmModelFormDialogProps["onCreate"]>();
		render(
			<WorkspaceLlmModelFormDialog
				open
				onOpenChange={vi.fn()}
				editing={null}
				isSubmitting={false}
				onCreate={onCreate}
				onUpdate={vi.fn()}
			/>,
		);
		expect(screen.getByRole("switch", { name: "Active" }).getAttribute("aria-checked")).toBe(
			"false",
		);
		expect(screen.queryByLabelText("Slug")).toBeNull();
		fireEvent.change(screen.getByLabelText("Display name"), { target: { value: "GPU coder" } });
		fireEvent.change(screen.getByLabelText("Upstream model ID"), {
			target: { value: "gpu-coder" },
		});
		fireEvent.click(screen.getByRole("button", { name: "Add inactive model" }));
		expect(onCreate).toHaveBeenCalledWith(expect.objectContaining({ enabled: false }));
	});

	it("sends no reasoning effort for a new model left at the provider default", () => {
		const onCreate = vi.fn<WorkspaceLlmModelFormDialogProps["onCreate"]>();
		render(
			<WorkspaceLlmModelFormDialog
				open
				onOpenChange={vi.fn()}
				editing={null}
				isSubmitting={false}
				onCreate={onCreate}
				onUpdate={vi.fn()}
			/>,
		);
		fireEvent.click(screen.getByRole("button", { name: "Limits and capabilities" }));
		expect(screen.getByRole("combobox", { name: "Reasoning effort" }).textContent).toContain(
			"Provider default",
		);
		fireEvent.change(screen.getByLabelText("Display name"), { target: { value: "GPU coder" } });
		fireEvent.change(screen.getByLabelText("Upstream model ID"), {
			target: { value: "gpu-coder" },
		});
		fireEvent.click(screen.getByRole("button", { name: "Add inactive model" }));
		expect(onCreate.mock.calls[0]?.[0].reasoningEffort).toBeUndefined();
	});

	it("keeps a model's effort on save and clears it when set back to the provider default", async () => {
		const onUpdate = vi.fn<WorkspaceLlmModelFormDialogProps["onUpdate"]>();
		const editing: WorkspaceLlmModel = {
			dataHandlingTier: "UNDECLARED",
			id: 3,
			slug: "gpt-5-high",
			displayName: "GPT-5 high",
			upstreamModelId: "gpt-5",
			connectionId: 1,
			connectionDisplayName: "OpenAI",
			enabled: false,
			readiness: "PRICE_MISSING",
			reasoningEffort: "HIGH",
			pricingMode: "UNPRICED",
			currency: "USD",
			limits: { contextWindow: 128_000, maxOutputTokens: 16_384, bounded: true },
			createdAt: new Date("2026-07-01T00:00:00Z"),
		};
		render(
			<WorkspaceLlmModelFormDialog
				open
				onOpenChange={vi.fn()}
				editing={editing}
				isSubmitting={false}
				onCreate={vi.fn()}
				onUpdate={onUpdate}
			/>,
		);
		fireEvent.click(screen.getByRole("button", { name: "Limits and capabilities" }));
		const select = screen.getByRole("combobox", { name: "Reasoning effort" });
		expect(select.textContent).toContain("High");
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
		expect(onUpdate.mock.calls[0]?.[1]).toMatchObject({ reasoningEffort: "HIGH" });

		await userEvent.click(select);
		await userEvent.click(await screen.findByRole("option", { name: "Provider default" }));
		await userEvent.click(screen.getByRole("button", { name: "Save changes" }));
		expect(onUpdate.mock.calls[1]?.[1]).toMatchObject({ clearReasoningEffort: true });
		expect(onUpdate.mock.calls[1]?.[1]).not.toHaveProperty("reasoningEffort");
	});

	it("keeps the upstream model identity immutable", () => {
		const onUpdate = vi.fn<WorkspaceLlmModelFormDialogProps["onUpdate"]>();
		const editing: WorkspaceLlmModel = {
			dataHandlingTier: "UNDECLARED",
			id: 1,
			slug: "gpt-5",
			displayName: "GPT-5",
			upstreamModelId: "gpt-5",
			connectionId: 1,
			connectionDisplayName: "OpenAI",
			enabled: false,
			readiness: "PRICE_MISSING",
			reasoningEffort: "MEDIUM",
			pricingMode: "UNPRICED",
			currency: "USD",
			limits: { contextWindow: 128_000, maxOutputTokens: 16_384, bounded: true },
			createdAt: new Date("2026-07-01T00:00:00Z"),
		};
		render(
			<WorkspaceLlmModelFormDialog
				open
				onOpenChange={vi.fn()}
				editing={editing}
				isSubmitting={false}
				onCreate={vi.fn()}
				onUpdate={onUpdate}
			/>,
		);
		expect(screen.getByLabelText<HTMLInputElement>("Upstream model ID").disabled).toBe(true);
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
		expect(onUpdate.mock.calls[0]?.[1]).not.toHaveProperty("upstreamModelId");
	});

	it("turns an active model off when its price becomes unknown", () => {
		const onUpdate = vi.fn<WorkspaceLlmModelFormDialogProps["onUpdate"]>();
		const editing: WorkspaceLlmModel = {
			dataHandlingTier: "UNDECLARED",
			id: 2,
			slug: "gpt-5-active",
			displayName: "GPT-5 active",
			upstreamModelId: "gpt-5",
			connectionId: 1,
			connectionDisplayName: "OpenAI",
			enabled: true,
			readiness: "READY",
			reasoningEffort: "MEDIUM",
			pricingMode: "PRICED",
			per1mInputUsd: 1,
			per1mOutputUsd: 2,
			currency: "USD",
			limits: { contextWindow: 128_000, maxOutputTokens: 16_384, bounded: true },
			createdAt: new Date("2026-07-01T00:00:00Z"),
		};
		render(
			<WorkspaceLlmModelFormDialog
				open
				onOpenChange={vi.fn()}
				editing={editing}
				isSubmitting={false}
				onCreate={vi.fn()}
				onUpdate={onUpdate}
			/>,
		);

		fireEvent.click(screen.getByRole("radio", { name: "Price not set" }));
		expect(screen.getByRole("switch", { name: "Active" }).getAttribute("aria-checked")).toBe(
			"false",
		);
		screen.getByText("Work on this model stops immediately");
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
		expect(onUpdate.mock.calls[0]?.[1]).toStrictEqual(expect.objectContaining({ enabled: false }));
	});

	it("opens a declared model with its operator selected and can clear its brand", async () => {
		const onUpdate = vi.fn();
		const editing: WorkspaceLlmModel = {
			dataHandlingTier: "CLOUD",
			operatedBy: "PROVIDER",
			brand: "QWEN",
			dataHandlingNote: "EU region",
			id: 3,
			slug: "gpt-5",
			displayName: "GPT-5",
			upstreamModelId: "gpt-5",
			connectionId: 1,
			connectionDisplayName: "OpenAI",
			enabled: false,
			readiness: "PRICE_MISSING",
			pricingMode: "UNPRICED",
			currency: "USD",
			limits: { contextWindow: 128_000, maxOutputTokens: 16_384, bounded: true },
			createdAt: new Date("2026-07-01T00:00:00Z"),
		};
		render(
			<WorkspaceLlmModelFormDialog
				open
				onOpenChange={vi.fn()}
				editing={editing}
				isSubmitting={false}
				onCreate={vi.fn()}
				onUpdate={onUpdate}
			/>,
		);

		expect(screen.getByRole("radio", { name: "A provider" }).getAttribute("aria-checked")).toBe(
			"true",
		);
		expect(screen.getByRole("button", { name: /^Model maker \(optional\)/u }).textContent).toContain(
			"Qwen",
		);
		screen.getByText("Cloud");
		expect(screen.queryByText(/stop serving/u)).toBeNull();
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
		expect(onUpdate.mock.calls[0]?.[1]).toStrictEqual(
			expect.objectContaining({
				operatedBy: "PROVIDER",
				brand: "QWEN",
				clearBrand: false,
				dataHandlingNote: "EU region",
			}),
		);
		await userEvent.click(screen.getByRole("button", { name: /^Model maker \(optional\)/u }));
		await userEvent.click(await screen.findByRole("option", { name: "Not listed or unknown" }));
		await userEvent.click(screen.getByRole("button", { name: "Save changes" }));
		expect(onUpdate.mock.calls[1]?.[1]).toStrictEqual(
			expect.objectContaining({ brand: undefined, clearBrand: true }),
		);

		fireEvent.click(screen.getByRole("button", { name: "Leave undeclared" }));
		screen.getByText("Assignments holding this model as Cloud stop serving");
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
		expect(onUpdate.mock.calls[2]?.[1]).toStrictEqual(
			expect.objectContaining({ operatedBy: undefined, clearDataHandling: true }),
		);
		fireEvent.click(screen.getByRole("radio", { name: "Your organization" }));
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
		expect(onUpdate).toHaveBeenCalledTimes(4);
		expect(onUpdate.mock.calls[3]?.[1]).toStrictEqual(
			expect.objectContaining({ operatedBy: "OWN_ORGANISATION", clearDataHandling: false }),
		);
	});
});
