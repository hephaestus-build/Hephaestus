import { act, cleanup, render, screen } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";

import { ToastHost } from "@/components/ui/ToastHost";
import { pageBridge } from "@/lib/page-tools/bridge";
import { toast } from "@/lib/toast";

afterEach(cleanup);

const message = "We could not open Ask Hephaestus.";

it("lets an agent read a message and its button, and leaves the press to the person", async () => {
	const retry = vi.fn<() => void>();
	render(<ToastHost />);
	act(() => {
		toast.error(message, {
			dismissible: false,
			action: { label: "Retry", onAction: retry, dismiss: false },
		});
	});
	await screen.findByRole("listitem", { name: message });

	const { agent } = await pageBridge();
	const entry = agent.snapshot().find((candidate) => candidate.component === "toast");
	expect(entry?.label).toBe(message);
	expect(entry?.buttons).toStrictEqual(["Retry"]);

	const result = await agent.act({ steps: [{ ref: message, action: "press", args: ["Retry"] }] });

	expect(result.ok).toBe(false);
	expect(retry).not.toHaveBeenCalled();
	screen.getByRole("listitem", { name: message });
});
