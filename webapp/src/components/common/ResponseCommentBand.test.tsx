import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";

import { deferred } from "@/test/async";

import { ResponseCommentBand, type ResponseCommentBandProps } from "./ResponseCommentBand";

const download = vi.hoisted(() => ({ code: undefined as Promise<never> | undefined }));
vi.mock("./ResponseChoice", async () => download.code);

describe("ResponseCommentBand", () => {
	it("sends and skips while its choice loads and after that load fails, and keeps the focus", async () => {
		const code = deferred<never>();
		download.code = code.promise;
		const onSend = vi.fn<NonNullable<ResponseCommentBandProps["onSend"]>>();
		const onSkip = vi.fn<NonNullable<ResponseCommentBandProps["onSkip"]>>();
		const user = userEvent.setup();
		render(
			<ResponseCommentBand
				name="Why you disagree"
				label="What is wrong?"
				placeholder="Optional"
				choice={{ label: "Also remove the comment", description: "It does not come back." }}
				onSend={onSend}
				onSkip={onSkip}
			/>,
		);

		await user.click(screen.getByRole("button", { name: "Skip" }));
		expect(onSkip).toHaveBeenCalledOnce();
		await user.type(screen.getByRole("textbox", { name: "What is wrong?" }), "Not my change.");
		await user.keyboard("{Enter}");
		expect(onSend).toHaveBeenLastCalledWith("Not my change.", false);
		expect(screen.queryByRole("alert")).toBeNull();

		code.reject(new TypeError("Failed to fetch dynamically imported module"));

		const alert = await screen.findByRole("alert");
		expect(alert.textContent).toContain("could not load");
		const field = screen.getByRole<HTMLInputElement>("textbox", { name: "What is wrong?" });
		expect(document.activeElement).toBe(field);
		expect(field.value).toBe("Not my change.");
		await user.click(screen.getByRole("button", { name: "Send" }));
		expect(onSend).toHaveBeenCalledTimes(2);
		expect(onSend).toHaveBeenLastCalledWith("Not my change.", false);
	});
});
