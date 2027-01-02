import { expect, fn, screen, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { FieldGroup } from "@/components/ui/field";
import { Stateful } from "@/stories/stateful";
import { expectClosedSelectShows, expectGenuinelyDisabled } from "@/test/controls";

import {
	connectionFieldsValueOf,
	LlmConnectionFields,
	type LlmConnectionFieldsValue,
} from "./LlmConnectionFields";

// Shared fields serve both admin consoles; a connection's endpoint is immutable after creation.
const meta = preview.meta({
	component: LlmConnectionFields,
	parameters: { layout: "padded" },
	args: {
		value: connectionFieldsValueOf(null),
		onChange: fn(),
		errors: {},
		isEdit: false,
		hasApiKey: false,
	},
	decorators: [
		(Story) => (
			<FieldGroup className="max-w-md">
				<Story />
			</FieldGroup>
		),
	],
	render: (args) => (
		<Stateful<LlmConnectionFieldsValue> initial={args.value}>
			{(value, setValue) => (
				<LlmConnectionFields
					{...args}
					value={value}
					onChange={(next) => {
						setValue(next);
						args.onChange(next);
					}}
				/>
			)}
		</Stateful>
	),
});

export const New = meta.story({
	play: async ({ canvas }) => {
		await expectClosedSelectShows(canvas, "Endpoint preset", "OpenAI");
		await expect(canvas.getByLabelText("Base URL")).toHaveAccessibleDescription(
			"The endpoint must serve the Chat Completions API. Hephaestus adds /chat/completions.",
		);
	},
});

export const PresetFillsTheUrl = meta.story({
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Endpoint preset" }));
		await userEvent.click(await screen.findByRole("option", { name: "Azure OpenAI v1" }));
		await expect(canvas.getByLabelText("Base URL")).toHaveValue(
			"https://RESOURCE.openai.azure.com/openai/v1",
		);
	},
});

/** Switching presets must preserve an administrator's typed URL. */
export const PresetKeepsATypedUrl = meta.story({
	args: {
		value: { ...connectionFieldsValueOf(null), baseUrl: "https://llm.example.test/v1" },
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Endpoint preset" }));
		await userEvent.click(await screen.findByRole("option", { name: "Other endpoint" }));
		await expect(canvas.getByLabelText("Base URL")).toHaveValue("https://llm.example.test/v1");
	},
});

export const EditReadOnlyEndpoint = meta.story({
	args: {
		value: connectionFieldsValueOf({
			displayName: "Completions",
			baseUrl: "https://api.openai.com/v1",
			authMode: "BEARER",
		}),
		isEdit: true,
		hasApiKey: true,
		apiKeyLast4: "ab12",
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("combobox", { name: "Endpoint preset" })).toBeNull();
		await expect(
			canvas.getByText("Endpoint and authentication cannot change. Add another provider instead."),
		).toBeVisible();
		await expectGenuinelyDisabled(canvas.getByLabelText("Base URL"));
		await expect(canvas.getByLabelText("API key")).toHaveAttribute(
			"placeholder",
			"Key ends in ab12",
		);
		const remove = canvas.getByRole("checkbox", { name: "Remove stored API key" });
		await userEvent.type(canvas.getByLabelText("API key"), "draft-key");
		await userEvent.click(canvas.getByRole("button", { name: "Show API key" }));
		await expect(canvas.getByLabelText("API key")).toHaveAttribute("type", "text");
		await userEvent.click(remove);
		await expectGenuinelyDisabled(canvas.getByRole("button", { name: "Show API key" }));
		await userEvent.click(remove);
		await expect(canvas.getByLabelText("API key")).toHaveValue("");
		await expect(canvas.getByLabelText("API key")).toHaveAttribute("type", "password");
	},
});
