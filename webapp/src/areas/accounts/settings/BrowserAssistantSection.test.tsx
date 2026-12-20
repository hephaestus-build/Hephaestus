import { render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";

import { pageBridge } from "@/lib/page-tools/bridge";

import { BrowserAssistantSection } from "./BrowserAssistantSection";

describe("BrowserAssistantSection", () => {
	// ADR 0170 decision 4: a grant that the page tools changed would be a bad record.
	it("keeps its switch from the page tools", async () => {
		const onGrantedChange = vi.fn<(granted: boolean) => void>();
		render(<BrowserAssistantSection granted={false} onGrantedChange={onGrantedChange} />);
		const { agent } = await pageBridge();

		screen.getByRole("switch");
		expect(agent.snapshot()).toStrictEqual([]);
		await expect(
			agent.act({
				steps: [
					{
						ref: "Let this browser’s assistant use Hephaestus pages",
						action: "setChecked",
						args: [true],
					},
				],
			}),
		).resolves.toMatchObject({ ok: false });
		expect(onGrantedChange).not.toHaveBeenCalled();
	});
});
