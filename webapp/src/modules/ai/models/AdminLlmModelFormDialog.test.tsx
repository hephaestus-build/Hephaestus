import { fireEvent, render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { computeAccessibleDescription } from "dom-accessibility-api";
import { assert, describe, expect, it, vi } from "vitest";

import type { LlmModel } from "@/api/types.gen";
import { hasText } from "@/lib/text";
import { validateLlmModelForm } from "@/modules/ai/models/llm-model-validation";
import { expectUnavailable } from "@/test/controls";

import {
	AdminLlmModelFormDialog,
	type AdminLlmModelFormDialogProps,
} from "./AdminLlmModelFormDialog";

function renderDialog(onSave = vi.fn<AdminLlmModelFormDialogProps["onSave"]>()) {
	render(
		<AdminLlmModelFormDialog
			open
			onOpenChange={vi.fn()}
			editing={null}
			workspaceOptions={[]}
			probedModelIds={[]}
			pending={false}
			onSave={onSave}
		/>,
	);
	return onSave;
}

describe("AdminLlmModelFormDialog", () => {
	it("creates a model inactive and shared with no workspace by default", async () => {
		const onSave = renderDialog();
		const active = screen.getByRole<HTMLButtonElement>("switch", { name: "Active" });
		expect(active.getAttribute("aria-checked")).toBe("false");
		await expectUnavailable(active);
		fireEvent.click(active);
		expect(active.getAttribute("aria-checked")).toBe("false");
		expect(screen.queryByLabelText("Slug")).toBeNull();
		fireEvent.change(screen.getByLabelText("Display name"), { target: { value: "GPT-5" } });
		fireEvent.change(screen.getByLabelText("Upstream model ID"), { target: { value: "gpt-5" } });
		fireEvent.click(screen.getByRole("button", { name: "Add model" }));
		const saved = onSave.mock.calls[0]?.[0];
		assert(saved);
		expect(saved.metadata.enabled).toBe(false);
		expect(saved.sharing).toStrictEqual({ visibility: "GRANTED", workspaceIds: [] });
	});

	it("keeps model identity and effort, and can reset effort to the provider default", async () => {
		const onSave = vi.fn<AdminLlmModelFormDialogProps["onSave"]>();
		const editing: LlmModel = {
			dataHandlingTier: "UNDECLARED",
			id: 1,
			slug: "gpt-5",
			displayName: "GPT-5",
			upstreamModelId: "gpt-5",
			connectionId: 1,
			connectionDisplayName: "OpenAI",
			enabled: false,
			readiness: "OFF",
			reasoningEffort: "MEDIUM",
			visibility: "PUBLIC",
			grantedWorkspaceIds: [],
			limits: { contextWindow: 128_000, maxOutputTokens: 16_384, bounded: true },
			createdAt: new Date("2026-07-01T00:00:00Z"),
		};
		render(
			<AdminLlmModelFormDialog
				open
				onOpenChange={vi.fn()}
				editing={editing}
				workspaceOptions={[]}
				probedModelIds={[]}
				pending={false}
				onSave={onSave}
			/>,
		);
		expect(screen.getByLabelText<HTMLInputElement>("Upstream model ID").disabled).toBe(true);
		expect(screen.queryByLabelText("Initial workspace access")).toBeNull();
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
		expect(onSave.mock.calls[0]?.[0].metadata).not.toHaveProperty("upstreamModelId");
		expect(onSave.mock.calls[0]?.[0]).not.toHaveProperty("sharing");
		expect(onSave.mock.calls[0]?.[0].metadata).toMatchObject({ reasoningEffort: "MEDIUM" });

		fireEvent.click(screen.getByRole("button", { name: "Limits and capabilities" }));
		const effort = screen.getByRole("combobox", {
			name: "Reasoning effort",
			description: /Supported levels and defaults depend on the model and provider/u,
		});
		await userEvent.click(effort);
		await userEvent.click(await screen.findByRole("option", { name: "Provider default" }));
		await userEvent.click(screen.getByRole("button", { name: "Save changes" }));
		expect(onSave.mock.calls[1]?.[0].metadata).toMatchObject({ clearReasoningEffort: true });
		expect(onSave.mock.calls[1]?.[0].metadata).not.toHaveProperty("reasoningEffort");
	});

	it("refuses an all-zero price, which the free option is for", () => {
		const onSave = renderDialog();
		fireEvent.change(screen.getByLabelText("Display name"), { target: { value: "GPT-5" } });
		fireEvent.change(screen.getByLabelText("Upstream model ID"), { target: { value: "gpt-5" } });
		fireEvent.click(screen.getByRole("radio", { name: "Price per 1M tokens" }));
		fireEvent.change(screen.getByLabelText(/^Input \(USD\)/u), { target: { value: "0" } });
		fireEvent.change(screen.getByLabelText(/^Output \(USD\)/u), { target: { value: "0" } });

		fireEvent.click(screen.getByRole("button", { name: "Add model" }));

		const rejection = validateLlmModelForm({
			displayName: "GPT-5",
			upstreamModelId: "gpt-5",
			contextWindow: "",
			maxOutputTokens: "",
			imageTokens: "",
			pricingMode: "PRICED",
			per1mInputUsd: 0,
			per1mOutputUsd: 0,
		}).per1mInputUsd;
		assert(hasText(rejection), "A priced model without a price must be rejected");
		screen.getByText(rejection);
		expect(onSave).not.toHaveBeenCalled();
	});

	it("says why a negative price was rejected, and keeps the minus sign that was typed", () => {
		const onSave = renderDialog();
		fireEvent.change(screen.getByLabelText("Display name"), { target: { value: "GPT-5" } });
		fireEvent.change(screen.getByLabelText("Upstream model ID"), { target: { value: "gpt-5" } });
		fireEvent.click(screen.getByRole("radio", { name: "Price per 1M tokens" }));
		const input = screen.getByLabelText(/^Input \(USD\)/u);
		fireEvent.change(input, { target: { value: "-1" } });
		fireEvent.change(screen.getByLabelText(/^Output \(USD\)/u), { target: { value: "2" } });
		fireEvent.blur(input);

		fireEvent.click(screen.getByRole("button", { name: "Add model" }));

		expect(screen.getByLabelText<HTMLInputElement>(/^Input \(USD\)/u).value).toBe("-1");
		screen.getByText("Enter a rate of 0 or more.");
		expect(onSave).not.toHaveBeenCalled();
	});

	it("says why an out-of-range token count was rejected, instead of a Save that does nothing", () => {
		const onSave = renderDialog();
		fireEvent.change(screen.getByLabelText("Display name"), { target: { value: "GPT-5" } });
		fireEvent.change(screen.getByLabelText("Upstream model ID"), { target: { value: "gpt-5" } });
		fireEvent.click(screen.getByRole("button", { name: "Limits and capabilities" }));
		const contextWindow = screen.getByLabelText(/^Context window/u);
		const maxOutput = screen.getByLabelText(/^Max output tokens/u);
		fireEvent.change(contextWindow, { target: { value: "3000000000" } });
		fireEvent.change(maxOutput, { target: { value: "3000000000" } });

		fireEvent.click(screen.getByRole("button", { name: "Add model" }));

		const rejected = validateLlmModelForm({
			displayName: "GPT-5",
			upstreamModelId: "gpt-5",
			contextWindow: "3000000000",
			maxOutputTokens: "3000000000",
			imageTokens: "",
			pricingMode: "UNPRICED",
		});
		expect(rejected.contextWindow).toMatch(/tokens or fewer/u);
		expect(onSave).not.toHaveBeenCalled();

		for (const [field, error] of [
			[contextWindow, rejected.contextWindow],
			[maxOutput, rejected.maxOutputTokens],
		] as const) {
			assert(hasText(error), "An out-of-range token count must have an error");
			expect(field.getAttribute("aria-invalid")).toBe("true");
			expect(computeAccessibleDescription(field)).toBe(error);
		}
		expect(within(screen.getByRole("dialog")).getAllByText(/tokens or fewer/u)).toHaveLength(2);

		fireEvent.change(contextWindow, { target: { value: "200000" } });
		fireEvent.change(maxOutput, { target: { value: "8000" } });
		fireEvent.click(screen.getByRole("button", { name: "Add model" }));
		expect(onSave).toHaveBeenCalledOnce();
	});

	it("turns an active model off when its price becomes unknown", () => {
		const onSave = vi.fn<AdminLlmModelFormDialogProps["onSave"]>();
		const editing: LlmModel = {
			dataHandlingTier: "CLOUD",
			operatedBy: "PROVIDER",
			id: 2,
			slug: "gpt-5-active",
			displayName: "GPT-5 active",
			upstreamModelId: "gpt-5",
			connectionId: 1,
			connectionDisplayName: "OpenAI",
			enabled: true,
			readiness: "NO_WORKSPACE_ACCESS",
			reasoningEffort: "MEDIUM",
			visibility: "GRANTED",
			grantedWorkspaceIds: [],
			currentPrice: {
				id: 1,
				pricingMode: "PRICED",
				per1mInputUsd: 1,
				per1mOutputUsd: 2,
				currency: "USD",
				effectiveFrom: new Date("2026-07-01T00:00:00Z"),
			},
			limits: { contextWindow: 128_000, maxOutputTokens: 16_384, bounded: true },
			createdAt: new Date("2026-07-01T00:00:00Z"),
		};
		const props = {
			open: true,
			onOpenChange: vi.fn(),
			workspaceOptions: [],
			probedModelIds: [],
			pending: false,
			onSave,
		} satisfies Omit<AdminLlmModelFormDialogProps, "editing">;
		const { rerender } = render(<AdminLlmModelFormDialog {...props} editing={editing} />);
		const regions = screen.getAllByRole("status");
		expect(regions.filter((region) => region.textContent === "")).toHaveLength(3);

		fireEvent.click(screen.getByRole("button", { name: "Leave undeclared" }));
		const tierWarning = screen.getByText("Assignments holding this model as Cloud stop serving");
		expect(regions).toContain(tierWarning.closest('[role="status"]'));

		rerender(
			<AdminLlmModelFormDialog {...props} editing={{ ...editing, limits: { bounded: false } }} />,
		);
		const limitsWarning = screen.getByText("This model cannot run yet");
		expect(regions).toContain(limitsWarning.closest('[role="status"]'));

		fireEvent.click(screen.getByRole("radio", { name: "No price set" }));
		expect(screen.getByRole("switch", { name: "Active" }).getAttribute("aria-checked")).toBe(
			"false",
		);
		const activeWarning = screen.getByText(
			"Work on this model stops immediately, in every workspace",
		);
		expect(regions).toContain(activeWarning.closest('[role="status"]'));
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
		expect(onSave.mock.calls[0]?.[0].metadata).toStrictEqual(
			expect.objectContaining({ enabled: false }),
		);
	});

	it("sends the declared operator and note without claiming to verify provider terms", () => {
		const onSave = renderDialog();
		fireEvent.change(screen.getByLabelText("Display name"), { target: { value: "GPT-5" } });
		fireEvent.change(screen.getByLabelText("Upstream model ID"), { target: { value: "gpt-5" } });
		fireEvent.click(screen.getByRole("button", { name: "Add model" }));
		expect(onSave.mock.calls[0]?.[0].metadata).toStrictEqual(
			expect.objectContaining({ operatedBy: undefined, dataHandlingNote: undefined }),
		);

		fireEvent.click(screen.getByRole("radio", { name: "A provider" }));
		fireEvent.change(screen.getByLabelText(/^Note for admins/u), {
			target: { value: "EU region, DPA renews 2027-01" },
		});
		screen.getByText("Cloud");
		fireEvent.click(screen.getByRole("button", { name: "Add model" }));
		expect(onSave.mock.calls[1]?.[0].metadata).toStrictEqual(
			expect.objectContaining({
				operatedBy: "PROVIDER",
				dataHandlingNote: "EU region, DPA renews 2027-01",
			}),
		);
	});

	it("lets a declared model go back to undeclared", () => {
		const onSave = renderDialog();
		fireEvent.change(screen.getByLabelText("Display name"), { target: { value: "GPT-5" } });
		fireEvent.change(screen.getByLabelText("Upstream model ID"), { target: { value: "gpt-5" } });
		fireEvent.click(screen.getByRole("radio", { name: "Your organization" }));
		fireEvent.click(screen.getByRole("button", { name: "Leave undeclared" }));
		expect(screen.queryByRole("button", { name: "Leave undeclared" })).toBeNull();
		// The cards clear too: the group stays controlled through the reset.
		expect(
			screen.getByRole("radio", { name: "Your organization" }).getAttribute("aria-checked"),
		).toBe("false");
		fireEvent.click(screen.getByRole("button", { name: "Add model" }));
		expect(onSave.mock.calls[0]?.[0].metadata).toStrictEqual(
			expect.objectContaining({ operatedBy: undefined }),
		);
	});
});
