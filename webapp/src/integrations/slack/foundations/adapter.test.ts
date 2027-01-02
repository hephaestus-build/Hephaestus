import { describe, expect, it } from "vitest";
import { adapter, channelTraits } from "@/integrations/slack/artwork";
import { messageState, channelState } from "@/integrations/slack/components/states";
import { Channel, Connect, Message, Private, Thread } from "./glyphs";

describe("Slack reference glyphs", () => {
	it("selects the private glyph even when a shared channel has conflicting traits", () => {
		expect(
			adapter.kind("chat.channel", [{ code: "PUBLIC" }, { code: "SHARED" }, { code: "PRIVATE" }]),
		).toBe(Private);
	});
	it("shows a hash only when the channel is public", () => {
		expect(adapter.kind("chat.channel", [{ code: "PUBLIC" }])).toBe(Channel);
		expect(adapter.kind("chat.channel", [{ code: "SHARED" }])).toBe(Message);
		expect(adapter.kind("chat.channel", [{ code: "SHARED" }, { code: "PUBLIC" }])).toBe(Channel);
		expect(adapter.kind("chat.channel", [{ code: "SLACK_CONNECT" }])).toBe(Connect);
		expect(adapter.kind("chat.channel")).toBe(Message);
	});
	it("keeps the lock and external membership independent", () => {
		const traits = [{ code: "PRIVATE" }, { code: "SLACK_CONNECT" }];
		expect(channelTraits(traits)).toStrictEqual({ visibility: "private", external: true });
		expect(adapter.kind("chat.channel", traits)).toBe(Private);
	});
	it("separates a thread from a message and leaves unknown kinds to the caller", () => {
		expect(adapter.kind("slack.thread")).toBe(Thread);
		expect(adapter.kind("chat.message")).toBe(Message);
		expect(adapter.kind("chat.unknown")).toBeUndefined();
	});
	it("keeps state specific to its kind", () => {
		expect(adapter.state("chat.message", "EDITED")).toBe(messageState.edited);
		expect(adapter.state("chat.message", "DELETED")).toBe(messageState.deleted);
		expect(adapter.state("chat.channel", "ARCHIVED")).toBe(channelState.archived);
		expect(adapter.state("slack.thread", "EDITED")).toBeUndefined();
		expect(adapter.state("slack.thread", "SETTLED")).toBeUndefined();
	});
});

it("distinguishes the first message from replies in a Slack thread", () => {
	expect(adapter.activity("CREATED")).toStrictEqual({
		label: "Posted first message",
		icon: Message,
		noun: { one: "first message", many: "first messages" },
		decisive: true,
	});
	expect(adapter.activity("REPLIED")).toStrictEqual({
		label: "Replied",
		icon: Thread,
		noun: { one: "reply", many: "replies" },
		decisive: false,
	});
	expect(adapter.activity("PUBLISHED")).toBeUndefined();
});
