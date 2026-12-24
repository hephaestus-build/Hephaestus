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
	tags: ["autodocs"],
	args: {
		pending: false,
		connections: mockConnections,
		modelCounts: { 1: 3, 2: 0 },
		loading: false,
		isError: false,
		mutatingIds: new Set<number>(),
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
		const reason = "To delete a connection, delete its models first.";
		const keeps = canvas.getByRole("button", { name: "Delete OpenAI production" });
		await expect(keeps).toBeDisabled();
		await expect(keeps).toHaveAccessibleDescription(reason);
		await expect(canvas.getByText(reason)).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Delete On-prem GPU (vLLM)" })).toBeEnabled();
	},
});

export const NothingKeepsModels = meta.story({
	args: { modelCounts: {} },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Delete OpenAI production" })).toBeEnabled();
		await expect(canvas.queryByText(/delete its models first/u)).toBeNull();
	},
});

export const KeyRefused = meta.story({
	args: {
		connections: mockConnections.map((connection) =>
			connection.id === 1 ? { ...connection, keyRefusedAt: daysBefore(3) } : connection,
		),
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
});

export const Loading = meta.story({
	args: { loading: true },
});

export const ErrorState = meta.story({
	args: { isError: true, error: new Error("Network error") },
});

export const Empty = meta.story({
	args: { connections: [], modelCounts: {} },
});

export const DeleteConfirm = meta.story({
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Delete On-prem GPU (vLLM)" }));
		const dialog = await screen.findByRole("alertdialog");
		await expect(dialog).toHaveTextContent("You cannot undo this.");
		await expect(dialog).not.toHaveTextContent(/models/u);
	},
});
