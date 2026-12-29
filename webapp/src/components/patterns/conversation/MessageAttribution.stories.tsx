import type { ReactNode } from "react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Message, MessageContent } from "@/components/ui/message";

import { expectNoPageOverflow } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";
import { AnswerUseDisclosure, UseGroup } from "./AnswerUseDisclosure";
import { MessageAttribution, MessageText } from "./MessageAttribution";

const meta = preview.type<{ args: { body: ReactNode } }>().meta({
	argTypes: { body: { control: false } },
	component: MessageAttribution,
	render: ({ body, ...args }) => (
		<Message>
			<MessageAttribution {...args} />
			<MessageContent>{body}</MessageContent>
		</Message>
	),
	parameters: { layout: "padded" },
	args: {
		speaker: { kind: "member", name: "Ada Lovelace" },
		createdAt: minutesBefore(7),
		body: <MessageText>Which interview should we read again?</MessageText>,
		grouped: false,
	},
});

/** A long display name wraps without pushing the time or the question off screen. */
export const LongName = meta.story({
	args: { speaker: { kind: "member", name: "Alexandra García Hernández de la Vega" } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/^Alexandra García/u)).toBeVisible();
		await expect(await canvas.findByText(/Which interview/u)).toBeVisible();
		await expectNoPageOverflow();
	},
});

/** The source list stays attached to the answer when the reader opens it with the keyboard. */
export const Sources = meta.story({
	args: {
		speaker: { kind: "hephaestus", ai: true },
		grouped: true,
		body: (
			<>
				<MessageText>The caregiver interview describes two attempts to book a visit.</MessageText>
				<AnswerUseDisclosure subject="Team discussion message 2">
					<UseGroup title="Read" items={["One observation", "2 messages in this thread"]} />
				</AnswerUseDisclosure>
			</>
		),
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("AI")).toBeVisible();
		const toggle = canvas.getByRole("button", {
			name: "What Hephaestus used (Team discussion message 2)",
		});
		await expect(toggle).toHaveAttribute("aria-expanded", "false");
		await userEvent.tab();
		await expect(toggle).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(await canvas.findByRole("region", { name: "Read" })).toBeVisible();
		await userEvent.keyboard("{Enter}");
		await expect(toggle).toHaveAttribute("aria-expanded", "false");
	},
});

/** An unrecognized message kind must never attribute the words to a person or to Hephaestus. */
export const UnknownSpeaker = meta.story({
	args: { speaker: { kind: "unknown" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Message")).toBeVisible();
		await expect(canvas.queryByText("Hephaestus")).toBeNull();
		await expect(canvas.queryByText("AI")).toBeNull();
	},
});
