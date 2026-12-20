import { cleanup, render, screen } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";

import { pageBridge } from "@/lib/page-tools/bridge";

import { type MessageVote, MessageActions } from "./MessageActions";

afterEach(cleanup);

it("lets an agent read the votes, and leaves casting one to the person", async () => {
	const onChange = vi.fn<(vote: MessageVote | null) => void>();
	render(
		<MessageActions
			subject="Hephaestus, 10:42"
			text="Your team asks for pull request descriptions."
			onCopy={vi.fn()}
			vote={{ value: "HELPFUL", onChange }}
		/>,
	);
	await screen.findByRole("button", { name: "Helpful (Hephaestus, 10:42)" });

	const { agent } = await pageBridge();
	const votes = agent.snapshot().filter((entry) => entry.component === "toggle");
	expect(votes.map(({ label, pressed }) => [label, pressed])).toStrictEqual([
		["Helpful (Hephaestus, 10:42)", true],
		["Not helpful (Hephaestus, 10:42)", false],
	]);

	const result = await agent.act({
		steps: [{ ref: "Not helpful (Hephaestus, 10:42)", action: "setPressed", args: [true] }],
	});

	expect(result.ok).toBe(false);
	expect(onChange).not.toHaveBeenCalled();
});
