import { fireEvent, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { setPlatform } from "@ui-sdk/core/testing";
import { afterEach, expect, it, vi } from "vitest";

import { ConversationComposer } from "./ConversationComposer";

afterEach(() => {
	setPlatform("other");
});

it.each([
	{
		pointer: "fine",
		enterKeyHint: "send",
		sentOnEnter: ["First line"],
		value: "",
		sentOnSend: "Second line",
	},
	{
		pointer: "coarse",
		enterKeyHint: "enter",
		sentOnEnter: [],
		value: "First line\n",
		sentOnSend: "First line\nSecond line",
	},
])(
	"with a $pointer pointer, the keyboard's key says $enterKeyHint and Enter sends $sentOnEnter",
	async ({ pointer, enterKeyHint, sentOnEnter, value, sentOnSend }) => {
		const media = window.matchMedia.bind(window);
		using _pointerMedia = vi
			.spyOn(window, "matchMedia")
			.mockImplementation((query) =>
				Object.assign(media(query), { matches: query === `(pointer: ${pointer})` }),
			);
		const user = userEvent.setup();
		const onSend = vi.fn<(text: string) => void>();
		render(
			<ConversationComposer
				label="Message Hephaestus"
				placeholder="Message Hephaestus"
				onSend={onSend}
			/>,
		);
		const field = screen.getByRole("textbox", { name: "Message Hephaestus" });
		expect(field.getAttribute("enterkeyhint")).toBe(enterKeyHint);

		await user.type(field, "First line{Enter}");
		expect(onSend.mock.calls.map(([text]) => text)).toStrictEqual(sentOnEnter);
		expect(field).toHaveProperty("value", value);

		// Send sends on any pointer.
		await user.type(field, "Second line");
		await user.click(screen.getByRole("button", { name: "Send message" }));
		expect(onSend).toHaveBeenLastCalledWith(sentOnSend);
		expect(document.activeElement === field).toBe(pointer === "fine");
	},
);

it("keeps focus on Stop if sending moves it there", async () => {
	const media = window.matchMedia.bind(window);
	using _pointerMedia = vi
		.spyOn(window, "matchMedia")
		.mockImplementation((query) =>
			Object.assign(media(query), { matches: query === "(pointer: fine)" }),
		);
	const user = userEvent.setup();
	render(
		<ConversationComposer
			label="Message Hephaestus"
			placeholder="Message Hephaestus"
			stop={{ label: "Stop answer", onStop: vi.fn() }}
			onSend={() => screen.getByRole("button", { name: "Stop answer" }).focus()}
		/>,
	);
	await user.type(screen.getByRole("textbox"), "What can I try?");
	await user.click(screen.getByRole("button", { name: "Send message" }));
	expect(document.activeElement).toBe(screen.getByRole("button", { name: "Stop answer" }));
});

it.each([
	{ platform: "apple", sends: "Meta", ignores: "Control" },
	{ platform: "other", sends: "Control", ignores: "Meta" },
] as const)(
	"with a coarse pointer on $platform, $sends with Enter sends and $ignores with Enter does not, for a tablet with a hardware keyboard",
	async ({ platform, sends, ignores }) => {
		setPlatform(platform);
		const media = window.matchMedia.bind(window);
		using _pointerMedia = vi
			.spyOn(window, "matchMedia")
			.mockImplementation((query) =>
				Object.assign(media(query), { matches: query === "(pointer: coarse)" }),
			);
		const user = userEvent.setup();
		const onSend = vi.fn<(text: string) => void>();
		render(
			<ConversationComposer
				label="Message Hephaestus"
				placeholder="Message Hephaestus"
				onSend={onSend}
			/>,
		);
		const field = screen.getByRole("textbox", { name: "Message Hephaestus" });

		await user.type(field, `From the keyboard{${ignores}>}{Enter}{/${ignores}}`);
		expect(onSend).not.toHaveBeenCalled();
		await user.keyboard(`{${sends}>}{Enter}{/${sends}}`);
		expect(onSend).toHaveBeenCalledWith("From the keyboard");
		expect(field).toHaveProperty("value", "");
	},
);

it("does not send on the Enter that confirms an input method's text", async () => {
	const user = userEvent.setup();
	const onSend = vi.fn<(text: string) => void>();
	render(
		<ConversationComposer
			label="Message Hephaestus"
			placeholder="Message Hephaestus"
			onSend={onSend}
		/>,
	);
	const field = screen.getByRole("textbox", { name: "Message Hephaestus" });
	await user.type(field, "日本");

	fireEvent.keyDown(field, { key: "Enter", isComposing: true });
	fireEvent.keyDown(field, { key: "Enter", keyCode: 229 });
	expect(onSend).not.toHaveBeenCalled();
	fireEvent.keyDown(field, { key: "Enter" });
	expect(onSend).toHaveBeenCalledWith("日本");
});
