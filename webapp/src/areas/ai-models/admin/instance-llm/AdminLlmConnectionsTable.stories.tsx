import { expect, fn, screen, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import type { LlmConnection } from "@/api/types.gen";
import { daysBefore } from "@/stories/story-clock";

import { AdminLlmConnectionsTable } from "./AdminLlmConnectionsTable";

const mockConnections: LlmConnection[] = [
	{
		id: 1,
		slug: "openai-production",
		displayName: "OpenAI production",
		authMode: "BEARER",
		apiProtocol: "openai-responses",
		purposes: ["PRACTICE_REVIEW", "CONVERSATION"],
		baseUrl: "https://openai-production.example.com/openai",
		enabled: true,
		hasApiKey: true,
		apiKeyLast4: "ab12",
		createdAt: new Date("2026-05-01T10:00:00Z"),
	},
	{
		id: 2,
		slug: "on-prem-gpu",
		displayName: "On-prem GPU (vLLM)",
		authMode: "BEARER",
		apiProtocol: "openai-completions",
		purposes: ["PRACTICE_REVIEW", "CONVERSATION"],
		baseUrl: "https://gpu.internal.example.com/v1",
		enabled: false,
		hasApiKey: false,
		createdAt: new Date("2026-05-10T10:00:00Z"),
	},
];

const meta = preview.meta({
	component: AdminLlmConnectionsTable,
	parameters: { layout: "padded" },
	args: {
		state: { status: "ready", connections: mockConnections },
		modelCounts: { 1: 3, 2: 0 },

		pending: { changes: new Set<number>(), toggles: new Set<number>() },
		selectedId: null,
		onSelect: fn(),
		onEdit: fn(),
		onToggleEnabled: fn(),
		onDelete: fn(),
		onAdd: fn(),
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const reason = "Delete the models on this connection first.";
		const keeps = canvas.getByRole("button", { name: "Delete OpenAI production" });
		await expect(keeps).toHaveAttribute("aria-disabled", "true");
		await expect(keeps).toHaveAccessibleDescription(reason);
		await expect(canvas.getByText(reason)).toBeVisible();
		await expect(
			canvas.getByRole("button", { name: "Delete On-prem GPU (vLLM)" }),
		).not.toHaveAttribute("aria-disabled", "true");
	},
});

/** An edit locks its row. Only the switch that is saving shows progress. */
export const ConcurrentChanges = meta.story({
	args: { pending: { changes: new Set([1]), toggles: new Set([2]) } },
	play: async ({ canvas }) => {
		const edited = canvas.getByRole("switch", { name: "OpenAI production" });
		await expect(edited).toBeDisabled();
		await expect(edited).not.toHaveAttribute("aria-busy", "true");
		await expect(canvas.getByRole("switch", { name: "On-prem GPU (vLLM)" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});

export const NothingKeepsModels = meta.story({
	args: { modelCounts: {} },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: "Delete OpenAI production" }),
		).not.toHaveAttribute("aria-disabled", "true");
		await expect(canvas.queryByText(/Delete the models on this connection first/u)).toBeNull();
	},
});

export const KeyRefused = meta.story({
	args: {
		state: {
			status: "ready",
			connections: mockConnections.map((connection) =>
				connection.id === 1 ? { ...connection, keyRefusedAt: daysBefore(3) } : connection,
			),
		},
	},
	play: async ({ canvas }) => {
		const alert = canvas.getByText("The provider refuses the API key of “OpenAI production”");
		await expect(alert).toBeVisible();
		await expect(canvas.getByText("3 days ago")).toBeVisible();
		await expect(canvas.queryByText(/On-prem GPU \(vLLM\)”/u)).toBeNull();
	},
});

export const SelectedRow = meta.story({
	args: { selectedId: 1 },
	play: async ({ canvas }) => {
		const current = canvas.getByRole("row", { current: true });
		await expect(current).toHaveTextContent("OpenAI production");
		await expect(
			canvas.getByRole("button", { name: "Manage models for OpenAI production" }),
		).not.toHaveAttribute("aria-expanded");
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("table", { name: "Provider connections on this instance", busy: true }),
		).toBeVisible();
	},
});

export const ErrorState = meta.story({
	args: {
		state: { status: "error", pending: false, error: new Error("Network error"), onRetry: fn() },
	},
	play: async ({ canvas, args }) => {
		await expect(canvas.queryByRole("table")).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		if (args.state.status !== "error") {
			throw new Error("Expected a failed read");
		}
		await expect(args.state.onRetry).toHaveBeenCalledOnce();
	},
});

export const Empty = meta.story({
	args: { state: { status: "ready", connections: [] }, modelCounts: {} },
});

export const DeleteConfirm = meta.story({
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Delete On-prem GPU (vLLM)" }));
		const dialog = await screen.findByRole("alertdialog");
		await expect(dialog).toHaveTextContent("You cannot undo this.");
		await expect(dialog).not.toHaveTextContent(/models/u);
	},
});
